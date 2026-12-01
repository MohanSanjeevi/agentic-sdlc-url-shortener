package com.example.urlshortener.web;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.util.ClientInfo;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Per-client-IP token-bucket rate limiting with separate budgets for writes, API reads and redirects.
 * Buckets live in a bounded Caffeine cache so idle clients are evicted automatically.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter implements WebFilter {

    private final AppProperties.RateLimit cfg;
    private final Cache<String, TokenBucket> buckets = Caffeine.newBuilder()
            .maximumSize(100_000)
            .expireAfterAccess(Duration.ofMinutes(10))
            .build();
    private final Counter rejected;

    public RateLimitFilter(AppProperties props, MeterRegistry registry) {
        this.cfg = props.rateLimit();
        this.rejected = Counter.builder("shortener.ratelimit.rejected").register(registry);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (!cfg.enabled() || path.startsWith("/actuator") || path.equals("/") || path.equals("/favicon.ico")
                || path.startsWith("/swagger-ui") || path.startsWith("/webjars/") || path.startsWith("/v3/api-docs")
                || path.equals("/openapi.yaml")) {
            return chain.filter(exchange);
        }

        HttpMethod method = exchange.getRequest().getMethod();
        String category;
        int limit;
        if (path.startsWith("/api/")) {
            boolean write = !(HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method)
                    || HttpMethod.OPTIONS.equals(method));
            category = write ? "write" : "read";
            limit = write ? cfg.writePerMinute() : cfg.readPerMinute();
        } else {
            category = "redirect";
            limit = cfg.redirectPerMinute();
        }

        String key = category + ":" + ClientInfo.clientIp(exchange.getRequest());
        TokenBucket bucket = buckets.get(key, k -> new TokenBucket(limit));
        boolean allowed = bucket.tryConsume();

        ServerHttpResponse response = exchange.getResponse();
        response.getHeaders().set("X-RateLimit-Limit", String.valueOf(limit));
        response.getHeaders().set("X-RateLimit-Remaining", String.valueOf(bucket.remaining()));

        if (allowed) {
            return chain.filter(exchange);
        }

        rejected.increment();
        long retryAfter = Math.max(1, bucket.secondsUntilNextToken());
        response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().set("Retry-After", String.valueOf(retryAfter));
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        String body = "{\"type\":\"about:blank\",\"title\":\"Too Many Requests\",\"status\":429,"
                + "\"detail\":\"Rate limit exceeded for " + category + " requests. Retry after "
                + retryAfter + "s.\",\"instance\":\"" + path.replace("\"", "") + "\"}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    /** Classic token bucket: capacity = per-minute limit, refilled continuously. */
    static final class TokenBucket {
        private final double capacity;
        private final double refillPerNano;
        private double tokens;
        private long lastRefill;

        TokenBucket(int perMinute) {
            this.capacity = perMinute;
            this.refillPerNano = perMinute / 60_000_000_000.0;
            this.tokens = perMinute;
            this.lastRefill = System.nanoTime();
        }

        synchronized boolean tryConsume() {
            refill();
            if (tokens >= 1) {
                tokens -= 1;
                return true;
            }
            return false;
        }

        synchronized int remaining() {
            refill();
            return (int) Math.floor(tokens);
        }

        synchronized long secondsUntilNextToken() {
            refill();
            double missing = 1 - tokens;
            if (missing <= 0) {
                return 0;
            }
            return (long) Math.ceil(missing / refillPerNano / 1_000_000_000.0);
        }

        private void refill() {
            long now = System.nanoTime();
            tokens = Math.min(capacity, tokens + (now - lastRefill) * refillPerNano);
            lastRefill = now;
        }
    }
}
