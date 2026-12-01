package com.example.urlshortener.service;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.domain.ShortUrl;
import com.example.urlshortener.dto.Dtos.CreateUrlRequest;
import com.example.urlshortener.dto.Dtos.PageResponse;
import com.example.urlshortener.dto.Dtos.UpdateUrlRequest;
import com.example.urlshortener.dto.Dtos.UrlResponse;
import com.example.urlshortener.exception.ApiException;
import com.example.urlshortener.repository.ClickEventRepository;
import com.example.urlshortener.repository.ShortUrlRepository;
import com.example.urlshortener.util.CodeGenerator;
import com.example.urlshortener.util.UrlValidator;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.Exceptions;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class UrlService {

    private static final Logger log = LoggerFactory.getLogger(UrlService.class);

    private static final Pattern ALIAS_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{3,32}$");
    private static final Set<String> RESERVED = Set.of(
            "api", "actuator", "health", "admin", "login", "logout", "static", "assets", "docs", "swagger");
    private static final int MAX_CODE_ATTEMPTS = 5;

    private final ShortUrlRepository urlRepo;
    private final ClickEventRepository clickRepo;
    private final CodeGenerator codeGenerator;
    private final UrlValidator urlValidator;
    private final AppProperties props;
    private final Duration dbTimeout;
    private final Cache<String, ShortUrl> redirectCache;
    private final Counter createdCounter;
    private final Counter redirectCounter;

    public UrlService(ShortUrlRepository urlRepo, ClickEventRepository clickRepo, CodeGenerator codeGenerator,
                      UrlValidator urlValidator, AppProperties props, MeterRegistry registry) {
        this.urlRepo = urlRepo;
        this.clickRepo = clickRepo;
        this.codeGenerator = codeGenerator;
        this.urlValidator = urlValidator;
        this.props = props;
        this.dbTimeout = props.dbTimeout();
        this.redirectCache = Caffeine.newBuilder()
                .maximumSize(props.cache().maxSize())
                .expireAfterWrite(props.cache().ttl())
                .recordStats()
                .build();
        CaffeineCacheMetrics.monitor(registry, redirectCache, "redirectCache");
        this.createdCounter = Counter.builder("shortener.urls.created").register(registry);
        this.redirectCounter = Counter.builder("shortener.redirects").register(registry);
    }

    // ---------------------------------------------------------------- create

    private record Prepared(String url, String alias, OffsetDateTime expiresAt) {
    }

    public Mono<UrlResponse> create(CreateUrlRequest req) {
        return Mono.fromCallable(() -> prepare(req))
                .flatMap(p -> p.alias() != null ? insertWithAlias(p) : insertWithRandomCode(p))
                .timeout(dbTimeout)
                .doOnNext(saved -> {
                    createdCounter.increment();
                    log.info("Created short URL code={} customAlias={}", saved.getCode(), saved.isCustomAlias());
                })
                .map(this::toResponse);
    }

    private Prepared prepare(CreateUrlRequest req) {
        String url = urlValidator.normalize(req.url());
        String alias = null;
        if (req.customAlias() != null && !req.customAlias().isBlank()) {
            alias = req.customAlias().trim();
            if (!ALIAS_PATTERN.matcher(alias).matches()) {
                throw ApiException.badRequest("customAlias may only contain letters, digits, '-' and '_' (3-32 chars)");
            }
            if (RESERVED.contains(alias.toLowerCase(Locale.ROOT))) {
                throw ApiException.badRequest("customAlias '" + alias + "' is reserved");
            }
        }
        if (req.ttlSeconds() != null && req.expiresAt() != null) {
            throw ApiException.badRequest("Provide either ttlSeconds or expiresAt, not both");
        }
        OffsetDateTime expiresAt = null;
        OffsetDateTime now = now();
        if (req.ttlSeconds() != null) {
            expiresAt = now.plusSeconds(req.ttlSeconds());
        } else if (req.expiresAt() != null) {
            if (!req.expiresAt().isAfter(now)) {
                throw ApiException.badRequest("expiresAt must be in the future");
            }
            expiresAt = req.expiresAt().withOffsetSameInstant(ZoneOffset.UTC);
        }
        return new Prepared(url, alias, expiresAt);
    }

    private Mono<ShortUrl> insertWithAlias(Prepared p) {
        ApiException taken = ApiException.conflict("customAlias '" + p.alias() + "' is already taken");
        return urlRepo.existsByCode(p.alias())
                .flatMap(exists -> exists
                        ? Mono.<ShortUrl>error(taken)
                        : urlRepo.save(newEntity(p.alias(), p, true)))
                // unique constraint covers the race between exists-check and insert
                .onErrorMap(DataIntegrityViolationException.class, e -> taken);
    }

    private Mono<ShortUrl> insertWithRandomCode(Prepared p) {
        // Mono.defer => a fresh code is generated on every retry attempt
        return Mono.defer(() -> urlRepo.save(newEntity(codeGenerator.generate(), p, false)))
                .retryWhen(Retry.max(MAX_CODE_ATTEMPTS)
                        .filter(DataIntegrityViolationException.class::isInstance)
                        .doBeforeRetry(sig -> log.warn("Code collision, retrying (attempt {})", sig.totalRetries() + 1)))
                .onErrorMap(Exceptions::isRetryExhausted, e -> new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE, "Could not allocate a unique code, please retry"));
    }

    private ShortUrl newEntity(String code, Prepared p, boolean customAlias) {
        OffsetDateTime now = now();
        ShortUrl u = new ShortUrl();
        u.setCode(code);
        u.setOriginalUrl(p.url());
        u.setCustomAlias(customAlias);
        u.setActive(true);
        u.setCreatedAt(now);
        u.setUpdatedAt(now);
        u.setExpiresAt(p.expiresAt());
        u.setClickCount(0);
        return u;
    }

    // ---------------------------------------------------------------- read

    public Mono<UrlResponse> get(String code) {
        return findOrThrow(code).map(this::toResponse);
    }

    public Mono<PageResponse<UrlResponse>> list(int page, int size) {
        if (page < 0) {
            return Mono.error(ApiException.badRequest("page must be >= 0"));
        }
        if (size < 1 || size > 100) {
            return Mono.error(ApiException.badRequest("size must be between 1 and 100"));
        }
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return urlRepo.findAllBy(pageable).map(this::toResponse).collectList()
                .zipWith(urlRepo.count())
                .timeout(dbTimeout)
                .map(t -> new PageResponse<>(t.getT1(), page, size, t.getT2(),
                        (int) Math.ceil(t.getT2() / (double) size)));
    }

    // ---------------------------------------------------------------- update / delete

    public Mono<UrlResponse> update(String code, UpdateUrlRequest req) {
        return findOrThrow(code)
                .flatMap(u -> {
                    if (req.url() != null) {
                        u.setOriginalUrl(urlValidator.normalize(req.url()));
                    }
                    if (req.active() != null) {
                        u.setActive(req.active());
                    }
                    if (Boolean.TRUE.equals(req.removeExpiry())) {
                        u.setExpiresAt(null);
                    } else if (req.expiresAt() != null) {
                        if (!req.expiresAt().isAfter(now())) {
                            return Mono.error(ApiException.badRequest("expiresAt must be in the future"));
                        }
                        u.setExpiresAt(req.expiresAt().withOffsetSameInstant(ZoneOffset.UTC));
                    }
                    u.setUpdatedAt(now());
                    return urlRepo.save(u);
                })
                .timeout(dbTimeout)
                .doOnNext(u -> redirectCache.invalidate(code))
                .map(this::toResponse);
    }

    public Mono<Void> delete(String code) {
        return urlRepo.deleteByCode(code)
                .flatMap(n -> n == 0
                        ? Mono.<Integer>error(ApiException.notFound(code))
                        : clickRepo.deleteByCode(code))
                .timeout(dbTimeout)
                .doOnSuccess(n -> {
                    redirectCache.invalidate(code);
                    log.info("Deleted short URL code={}", code);
                })
                .then();
    }

    // ---------------------------------------------------------------- redirect

    /** Resolves a code to its target URL, served from cache when possible. */
    public Mono<String> resolve(String code) {
        ShortUrl cached = redirectCache.getIfPresent(code);
        Mono<ShortUrl> source = cached != null
                ? Mono.just(cached)
                : urlRepo.findByCode(code).timeout(dbTimeout).doOnNext(u -> redirectCache.put(code, u));

        return source
                .switchIfEmpty(Mono.error(() -> ApiException.notFound(code)))
                .flatMap(u -> {
                    if (!u.isActive()) {
                        return Mono.error(ApiException.gone("Short URL '" + code + "' has been disabled"));
                    }
                    if (u.isExpired(now())) {
                        return Mono.error(ApiException.gone("Short URL '" + code + "' has expired"));
                    }
                    redirectCounter.increment();
                    return Mono.just(u.getOriginalUrl());
                });
    }

    // ---------------------------------------------------------------- helpers

    public Mono<ShortUrl> findOrThrow(String code) {
        return urlRepo.findByCode(code)
                .timeout(dbTimeout)
                .switchIfEmpty(Mono.error(() -> ApiException.notFound(code)));
    }

    public UrlResponse toResponse(ShortUrl u) {
        return new UrlResponse(
                u.getCode(),
                props.normalizedBaseUrl() + "/" + u.getCode(),
                u.getOriginalUrl(),
                u.isCustomAlias(),
                u.isActive(),
                u.getCreatedAt(),
                u.getUpdatedAt(),
                u.getExpiresAt(),
                u.getClickCount(),
                u.getLastAccessedAt());
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }
}
