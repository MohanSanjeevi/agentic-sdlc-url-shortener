package com.example.urlshortener.analytics;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.domain.ClickEvent;
import com.example.urlshortener.repository.ClickEventRepository;
import com.example.urlshortener.repository.ShortUrlRepository;
import com.example.urlshortener.util.ClientInfo;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.stream.Collectors;

/**
 * Decouples click tracking from the redirect path.
 * <ul>
 *   <li>Redirects only do a non-blocking {@code offer()} into a bounded queue, so a slow DB never slows redirects.</li>
 *   <li>A background loop flushes in batches (insert events + one counter UPDATE per code).</li>
 *   <li>If the queue is full, events are dropped and counted (load shedding) instead of exhausting memory.</li>
 *   <li>On shutdown the remaining events are flushed.</li>
 * </ul>
 */
@Component
public class ClickEventBuffer {

    private static final Logger log = LoggerFactory.getLogger(ClickEventBuffer.class);

    private final BlockingQueue<ClickEvent> queue;
    private final ClickEventRepository clickRepo;
    private final ShortUrlRepository urlRepo;
    private final AppProperties.Analytics cfg;
    private final Counter accepted;
    private final Counter dropped;
    private final Counter persisted;
    private final Counter failed;
    private Disposable loop;

    public ClickEventBuffer(ClickEventRepository clickRepo, ShortUrlRepository urlRepo,
                            AppProperties props, MeterRegistry registry) {
        this.clickRepo = clickRepo;
        this.urlRepo = urlRepo;
        this.cfg = props.analytics();
        this.queue = new LinkedBlockingQueue<>(cfg.queueCapacity());
        this.accepted = Counter.builder("shortener.clicks.accepted").register(registry);
        this.dropped = Counter.builder("shortener.clicks.dropped").register(registry);
        this.persisted = Counter.builder("shortener.clicks.persisted").register(registry);
        this.failed = Counter.builder("shortener.clicks.failed").register(registry);
        Gauge.builder("shortener.clicks.queue.size", queue, BlockingQueue::size).register(registry);
    }

    @PostConstruct
    void start() {
        loop = Flux.interval(cfg.flushInterval())
                .onBackpressureDrop()
                .concatMap(tick -> flushAll())
                .subscribe();
        log.info("Click analytics buffer started (capacity={}, batch={}, interval={})",
                cfg.queueCapacity(), cfg.batchSize(), cfg.flushInterval());
    }

    @PreDestroy
    void stop() {
        if (loop != null) {
            loop.dispose();
        }
        Integer remaining = flushAll().onErrorReturn(0).block(Duration.ofSeconds(10));
        log.info("Click analytics buffer stopped, flushed {} pending events", remaining);
    }

    /** Called on every successful redirect. Never blocks. */
    public void record(String code, ServerHttpRequest request) {
        HttpHeaders h = request.getHeaders();
        ClientInfo.Agent agent = ClientInfo.parseUserAgent(h.getFirst(HttpHeaders.USER_AGENT));
        ClickEvent event = new ClickEvent(
                code,
                OffsetDateTime.now(ZoneOffset.UTC),
                ClientInfo.hashIp(ClientInfo.clientIp(request), cfg.ipSalt()),
                ClientInfo.referrerHost(h.getFirst(HttpHeaders.REFERER)),
                agent.browser(),
                agent.os(),
                agent.deviceType());
        if (queue.offer(event)) {
            accepted.increment();
        } else {
            dropped.increment();
            log.warn("Click queue full ({}), dropping event for code={}", cfg.queueCapacity(), code);
        }
    }

    /** Flushes until the queue is drained. Emits the number of events persisted. */
    public Mono<Integer> flushAll() {
        return flushBatch()
                .expand(n -> n >= cfg.batchSize() ? flushBatch() : Mono.empty())
                .reduce(0, Integer::sum);
    }

    private Mono<Integer> flushBatch() {
        return Mono.defer(() -> {
            List<ClickEvent> batch = new ArrayList<>(cfg.batchSize());
            queue.drainTo(batch, cfg.batchSize());
            if (batch.isEmpty()) {
                return Mono.just(0);
            }
            Map<String, Long> perCode = batch.stream()
                    .collect(Collectors.groupingBy(ClickEvent::getCode, Collectors.counting()));
            OffsetDateTime ts = OffsetDateTime.now(ZoneOffset.UTC);

            return clickRepo.saveAll(batch)
                    .then(Flux.fromIterable(perCode.entrySet())
                            .concatMap(e -> urlRepo.incrementClicks(e.getKey(), e.getValue(), ts))
                            .then())
                    .thenReturn(batch.size())
                    .doOnNext(n -> persisted.increment(n))
                    .onErrorResume(ex -> {
                        failed.increment(batch.size());
                        log.error("Failed to persist {} click events: {}", batch.size(), ex.toString());
                        return Mono.just(0);
                    });
        });
    }

    public int queueSize() {
        return queue.size();
    }

    public int capacity() {
        return cfg.queueCapacity();
    }

    public double droppedCount() {
        return dropped.count();
    }
}
