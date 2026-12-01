package com.example.sdlc.playbook;

import com.example.sdlc.playbook.Recipe.Ac;
import com.example.sdlc.playbook.Recipe.Adr;
import com.example.sdlc.playbook.Recipe.Kind;
import com.example.sdlc.playbook.Recipe.Risk;
import com.example.sdlc.playbook.Recipe.Task;
import com.example.sdlc.workspace.FileChange;

import java.util.List;
import java.util.Map;

/** GREENFIELD: a brand-new "link health" bounded context (scheduled destination probing + API). */
final class LinkHealthRecipe {

    private LinkHealthRecipe() {
    }

    static final String PKG = "src/main/java/com/example/urlshortener/linkhealth/";
    static final String TPKG = "src/test/java/com/example/urlshortener/linkhealth/";

    static Recipe recipe() {
        return new Recipe(
                "LINK_HEALTH",
                "Link health monitoring for short-link destinations",
                "GREENFIELD",
                List.of("health", "broken link", "dead link", "probe", "link checker", "destination check"),
                "Short links silently rot when their destinations go away. Periodically probe each active link's "
                        + "destination, persist the latest result and expose per-link and fleet-wide health via the API.",
                List.of("Scheduled background job probes active short links' destinations (HTTP HEAD)",
                        "Persist the latest probe result per link (status, HTTP code, latency, error, consecutive failures)",
                        "GET /api/v1/urls/{code}/health returns the link's latest health (UNCHECKED when never probed)",
                        "POST /api/v1/urls/{code}/health/check triggers an on-demand probe",
                        "GET /api/v1/link-health/report returns counts per status and the list of broken links"),
                List.of("Probing must never block or slow the redirect path",
                        "Each probe has a hard timeout (default 5s) and bounded concurrency (4)",
                        "Feature can be disabled via app.link-health.enabled=false"),
                List.of(new Ac("LH-AC1", "2xx/3xx responses are HEALTHY; 401/403/405/429 count as reachable; other 4xx/5xx are BROKEN; network errors are UNREACHABLE"),
                        new Ac("LH-AC2", "GET /api/v1/urls/{code}/health returns UNCHECKED for a link that was never probed"),
                        new Ac("LH-AC3", "On-demand check records a result and returns it"),
                        new Ac("LH-AC4", "GET /api/v1/link-health/report returns totals per status")),
                List.of("src/main/resources/schema.sql",
                        "src/main/java/com/example/urlshortener/repository/ShortUrlRepository.java",
                        "src/main/java/com/example/urlshortener/service/UrlService.java"),
                List.of("urlRepo.findAll(", "findOrThrow("),
                true,
                List.of("NEW GET /api/v1/urls/{code}/health", "NEW POST /api/v1/urls/{code}/health/check",
                        "NEW GET /api/v1/link-health/report"),
                List.of("linkhealth.LinkHealth (entity, table link_health)", "linkhealth.LinkHealthRepository",
                        "linkhealth.LinkHealthClassifier (pure function, unit-testable)",
                        "linkhealth.LinkHealthChecker (scheduler + WebClient prober)",
                        "linkhealth.LinkHealthController (REST)"),
                List.of(new Adr("ADR-LH-1", "Separate table instead of columns on short_url",
                        "Health data changes on a different cadence than link metadata and is written by a background job.",
                        List.of("A: add columns to short_url", "B: new link_health table keyed by code"),
                        "B: new link_health table (one row per code, upserted)",
                        "No write contention with redirects/click counters; additive migration; orphan rows possible after a link is deleted (acceptable, tiny)."),
                        new Adr("ADR-LH-2", "Probe with HEAD via the reactive WebClient, no redirect following",
                                "Probing must be cheap for targets and non-blocking for us.",
                                List.of("A: GET full body", "B: HEAD, treat 405 as reachable"),
                                "B: HEAD with 5s timeout, concurrency 4, redirects not followed",
                                "Some servers mishandle HEAD; 405 is treated as reachable to avoid false BROKEN results.")),
                List.of(new Risk("R-LH-1", "Server-side requests to user-supplied URLs (SSRF) could reach internal services",
                                "MEDIUM", "HIGH", "Do not follow redirects; optional private-address guard (enabled when the design review asks for it)"),
                        new Risk("R-LH-2", "Probing hammers third-party sites", "LOW", "MEDIUM",
                                "15-minute interval, HEAD only, bounded concurrency"),
                        new Risk("R-LH-3", "Schema change on shared database", "LOW", "MEDIUM",
                                "Additive CREATE TABLE IF NOT EXISTS; no existing table altered")),
                List.of(
                        new Task("LH-T1", "Schema: link_health table", Kind.IMPL, List.of("src/main/resources/schema.sql"),
                                List.of(), List.of("LH-AC3"), p -> List.of(FileChange.append("src/main/resources/schema.sql", SCHEMA))),
                        new Task("LH-T2", "Domain + repository + classifier", Kind.IMPL,
                                List.of(PKG + "LinkHealth.java", PKG + "LinkHealthRepository.java", PKG + "LinkHealthClassifier.java"),
                                List.of("LH-T1"), List.of("LH-AC1"), p -> List.of(
                                FileChange.create(PKG + "LinkHealth.java", ENTITY),
                                FileChange.create(PKG + "LinkHealthRepository.java", REPOSITORY),
                                FileChange.create(PKG + "LinkHealthClassifier.java", classifier(guard(p))))),
                        new Task("LH-T3", "Prober / scheduler", Kind.IMPL, List.of(PKG + "LinkHealthChecker.java"),
                                List.of("LH-T2"), List.of("LH-AC3"), p -> List.of(
                                FileChange.create(PKG + "LinkHealthChecker.java", checker(guard(p))))),
                        new Task("LH-T4", "REST API", Kind.IMPL, List.of(PKG + "LinkHealthController.java"),
                                List.of("LH-T3"), List.of("LH-AC2", "LH-AC3", "LH-AC4"), p -> List.of(
                                FileChange.create(PKG + "LinkHealthController.java", CONTROLLER))),
                        new Task("LH-T5", "Unit + integration tests", Kind.TEST,
                                List.of(TPKG + "LinkHealthClassifierTest.java", TPKG + "LinkHealthApiIntegrationTest.java"),
                                List.of(), List.of("LH-AC1", "LH-AC2", "LH-AC3", "LH-AC4"), p -> List.of(
                                FileChange.create(TPKG + "LinkHealthClassifierTest.java", classifierTest(guard(p))),
                                FileChange.create(TPKG + "LinkHealthApiIntegrationTest.java", apiTest(guard(p))))),
                        new Task("LH-T6", "Feature documentation", Kind.DOC, List.of("docs/features/link-health.md", "README.md"),
                                List.of(), List.of(), p -> List.of(
                                FileChange.create("docs/features/link-health.md", doc(guard(p))),
                                FileChange.append("README.md", README)))),
                List.of("Probing every 15 minutes is fresh enough for dashboards", "HEAD is supported by most destinations"),
                List.of("Alerting / notifications on broken links", "Historical health time series"));
    }

    private static boolean guard(Map<String, Object> p) {
        return Boolean.TRUE.equals(p.get("ssrfGuard"));
    }

    static final String SCHEMA = """

            CREATE TABLE IF NOT EXISTS link_health (
                id                   BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                code                 VARCHAR(32) NOT NULL,
                status               VARCHAR(16) NOT NULL,
                http_status          INT,
                latency_ms           BIGINT,
                error                VARCHAR(255),
                checked_at           TIMESTAMP WITH TIME ZONE NOT NULL,
                consecutive_failures INT NOT NULL DEFAULT 0,
                CONSTRAINT uk_link_health_code UNIQUE (code)
            );
            """;

    static final String ENTITY = """
            package com.example.urlshortener.linkhealth;

            import org.springframework.data.annotation.Id;
            import org.springframework.data.relational.core.mapping.Column;
            import org.springframework.data.relational.core.mapping.Table;

            import java.time.OffsetDateTime;

            /** Latest probe result for one short link's destination. */
            @Table("link_health")
            public class LinkHealth {

                @Id
                private Long id;

                @Column("code")
                private String code;

                /** HEALTHY, BROKEN, UNREACHABLE or SKIPPED. */
                @Column("status")
                private String status;

                @Column("http_status")
                private Integer httpStatus;

                @Column("latency_ms")
                private Long latencyMs;

                @Column("error")
                private String error;

                @Column("checked_at")
                private OffsetDateTime checkedAt;

                @Column("consecutive_failures")
                private int consecutiveFailures;

                public Long getId() { return id; }
                public void setId(Long id) { this.id = id; }
                public String getCode() { return code; }
                public void setCode(String code) { this.code = code; }
                public String getStatus() { return status; }
                public void setStatus(String status) { this.status = status; }
                public Integer getHttpStatus() { return httpStatus; }
                public void setHttpStatus(Integer httpStatus) { this.httpStatus = httpStatus; }
                public Long getLatencyMs() { return latencyMs; }
                public void setLatencyMs(Long latencyMs) { this.latencyMs = latencyMs; }
                public String getError() { return error; }
                public void setError(String error) { this.error = error; }
                public OffsetDateTime getCheckedAt() { return checkedAt; }
                public void setCheckedAt(OffsetDateTime checkedAt) { this.checkedAt = checkedAt; }
                public int getConsecutiveFailures() { return consecutiveFailures; }
                public void setConsecutiveFailures(int consecutiveFailures) { this.consecutiveFailures = consecutiveFailures; }
            }
            """;

    static final String REPOSITORY = """
            package com.example.urlshortener.linkhealth;

            import org.springframework.data.repository.reactive.ReactiveCrudRepository;
            import reactor.core.publisher.Flux;
            import reactor.core.publisher.Mono;

            public interface LinkHealthRepository extends ReactiveCrudRepository<LinkHealth, Long> {

                Mono<LinkHealth> findByCode(String code);

                Flux<LinkHealth> findByStatus(String status);
            }
            """;

    static String classifier(boolean guard) {
        String guardMethod = !guard ? "" : """

                    /**
                     * SSRF guard (added after design review): literal private, loopback and link-local
                     * addresses are never probed. No DNS lookup is performed here.
                     */
                    public static boolean isPrivateOrLocalHost(String host) {
                        if (host == null) {
                            return true;
                        }
                        String h = host.toLowerCase(java.util.Locale.ROOT);
                        if (h.startsWith("[") && h.endsWith("]")) {
                            h = h.substring(1, h.length() - 1);
                        }
                        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal")) {
                            return true;
                        }
                        String[] p = h.split("[.]");
                        if (p.length == 4 && h.chars().allMatch(c -> c == '.' || Character.isDigit(c))) {
                            int a = Integer.parseInt(p[0]);
                            int b = Integer.parseInt(p[1]);
                            return a == 10 || a == 127 || a == 0 || (a == 169 && b == 254)
                                    || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168);
                        }
                        return h.equals("::1") || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80");
                    }
                """;
        return """
                package com.example.urlshortener.linkhealth;

                /** Pure classification rules, kept free of I/O so they are trivially unit-testable. */
                public final class LinkHealthClassifier {

                    public static final String HEALTHY = "HEALTHY";
                    public static final String BROKEN = "BROKEN";
                    public static final String UNREACHABLE = "UNREACHABLE";
                    public static final String SKIPPED = "SKIPPED";
                    public static final String UNCHECKED = "UNCHECKED";

                    private LinkHealthClassifier() {
                    }

                    public static String classify(Integer httpStatus, Throwable error) {
                        if (error != null || httpStatus == null) {
                            return UNREACHABLE;
                        }
                        if (httpStatus >= 200 && httpStatus < 400) {
                            return HEALTHY;
                        }
                        // Reachable but restricted (auth, HEAD not allowed, throttled): the destination exists.
                        if (httpStatus == 401 || httpStatus == 403 || httpStatus == 405 || httpStatus == 429) {
                            return HEALTHY;
                        }
                        return BROKEN;
                    }
                """ + guardMethod + "}\n";
    }

    static String checker(boolean guard) {
        String guardBlock = !guard ? "" : """
                        String host = URI.create(url.getOriginalUrl()).getHost();
                        if (LinkHealthClassifier.isPrivateOrLocalHost(host)) {
                            LinkHealth skipped = result(url.getCode(), null, null, System.nanoTime());
                            skipped.setStatus(LinkHealthClassifier.SKIPPED);
                            skipped.setError("Private or local address: not probed (SSRF guard)");
                            return upsert(skipped);
                        }
                """;
        return """
                package com.example.urlshortener.linkhealth;

                import com.example.urlshortener.domain.ShortUrl;
                import com.example.urlshortener.repository.ShortUrlRepository;
                import jakarta.annotation.PostConstruct;
                import jakarta.annotation.PreDestroy;
                import org.slf4j.Logger;
                import org.slf4j.LoggerFactory;
                import org.springframework.beans.factory.annotation.Value;
                import org.springframework.stereotype.Component;
                import org.springframework.web.reactive.function.client.WebClient;
                import reactor.core.Disposable;
                import reactor.core.publisher.Flux;
                import reactor.core.publisher.Mono;

                import java.net.URI;
                import java.time.Duration;
                import java.time.OffsetDateTime;
                import java.time.ZoneOffset;

                /**
                 * Periodically probes active links' destinations with HEAD requests. Runs entirely off the
                 * redirect path; failures are logged and never propagate.
                 */
                @Component
                public class LinkHealthChecker {

                    private static final Logger log = LoggerFactory.getLogger(LinkHealthChecker.class);
                    private static final int CONCURRENCY = 4;

                    private final ShortUrlRepository urlRepo;
                    private final LinkHealthRepository healthRepo;
                    private final WebClient client;
                    private final boolean enabled;
                    private final Duration interval;
                    private final int batchSize;
                    private final Duration timeout;
                    private Disposable loop;

                    public LinkHealthChecker(ShortUrlRepository urlRepo,
                                             LinkHealthRepository healthRepo,
                                             WebClient.Builder webClientBuilder,
                                             @Value("${app.link-health.enabled:true}") boolean enabled,
                                             @Value("${app.link-health.interval:15m}") Duration interval,
                                             @Value("${app.link-health.batch-size:200}") int batchSize,
                                             @Value("${app.link-health.timeout:5s}") Duration timeout) {
                        this.urlRepo = urlRepo;
                        this.healthRepo = healthRepo;
                        this.client = webClientBuilder.build(); // reactor-netty does not follow redirects by default
                        this.enabled = enabled;
                        this.interval = interval;
                        this.batchSize = batchSize;
                        this.timeout = timeout;
                    }

                    @PostConstruct
                    void start() {
                        if (!enabled) {
                            log.info("Link health checker disabled");
                            return;
                        }
                        loop = Flux.interval(interval, interval)
                                .onBackpressureDrop()
                                .concatMap(tick -> runCycle().onErrorResume(e -> {
                                    log.warn("Link health cycle failed: {}", e.toString());
                                    return Mono.just(0L);
                                }))
                                .subscribe(n -> log.info("Link health cycle probed {} link(s)", n));
                    }

                    @PreDestroy
                    void stop() {
                        if (loop != null) {
                            loop.dispose();
                        }
                    }

                    /** One probing pass over (at most batchSize) active links. */
                    public Mono<Long> runCycle() {
                        return urlRepo.findAll()
                                .filter(ShortUrl::isActive)
                                .take(batchSize)
                                .flatMap(this::probe, CONCURRENCY)
                                .count();
                    }

                    public Mono<LinkHealth> probe(ShortUrl url) {
                """ + guardBlock + """
                        long t0 = System.nanoTime();
                        return client.head()
                                .uri(URI.create(url.getOriginalUrl()))
                                .exchangeToMono(res -> res.releaseBody().thenReturn(res.statusCode().value()))
                                .timeout(timeout)
                                .map(status -> result(url.getCode(), status, null, t0))
                                .onErrorResume(e -> Mono.just(result(url.getCode(), null, e, t0)))
                                .flatMap(this::upsert);
                    }

                    private LinkHealth result(String code, Integer status, Throwable error, long t0) {
                        LinkHealth h = new LinkHealth();
                        h.setCode(code);
                        h.setHttpStatus(status);
                        h.setStatus(LinkHealthClassifier.classify(status, error));
                        h.setLatencyMs((System.nanoTime() - t0) / 1_000_000);
                        h.setCheckedAt(OffsetDateTime.now(ZoneOffset.UTC));
                        if (error != null) {
                            String msg = error.getClass().getSimpleName() + ": " + error.getMessage();
                            h.setError(msg.length() > 255 ? msg.substring(0, 255) : msg);
                        }
                        return h;
                    }

                    private Mono<LinkHealth> upsert(LinkHealth r) {
                        boolean healthy = LinkHealthClassifier.HEALTHY.equals(r.getStatus())
                                || LinkHealthClassifier.SKIPPED.equals(r.getStatus());
                        return healthRepo.findByCode(r.getCode())
                                .map(existing -> {
                                    existing.setStatus(r.getStatus());
                                    existing.setHttpStatus(r.getHttpStatus());
                                    existing.setLatencyMs(r.getLatencyMs());
                                    existing.setError(r.getError());
                                    existing.setCheckedAt(r.getCheckedAt());
                                    existing.setConsecutiveFailures(healthy ? 0 : existing.getConsecutiveFailures() + 1);
                                    return existing;
                                })
                                .defaultIfEmpty(withFailures(r, healthy ? 0 : 1))
                                .flatMap(healthRepo::save);
                    }

                    private static LinkHealth withFailures(LinkHealth r, int failures) {
                        r.setConsecutiveFailures(failures);
                        return r;
                    }
                }
                """;
    }

    static final String CONTROLLER = """
            package com.example.urlshortener.linkhealth;

            import com.example.urlshortener.service.UrlService;
            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.PathVariable;
            import org.springframework.web.bind.annotation.PostMapping;
            import org.springframework.web.bind.annotation.RequestMapping;
            import org.springframework.web.bind.annotation.RestController;
            import reactor.core.publisher.Mono;

            import java.time.OffsetDateTime;
            import java.util.LinkedHashMap;
            import java.util.List;
            import java.util.Map;
            import java.util.TreeMap;

            @RestController
            @RequestMapping("/api/v1")
            public class LinkHealthController {

                public record LinkHealthResponse(String code, String status, Integer httpStatus, Long latencyMs,
                                                 String error, OffsetDateTime checkedAt, int consecutiveFailures) {
                    static LinkHealthResponse of(LinkHealth h) {
                        return new LinkHealthResponse(h.getCode(), h.getStatus(), h.getHttpStatus(), h.getLatencyMs(),
                                h.getError(), h.getCheckedAt(), h.getConsecutiveFailures());
                    }

                    static LinkHealthResponse unchecked(String code) {
                        return new LinkHealthResponse(code, LinkHealthClassifier.UNCHECKED, null, null, null, null, 0);
                    }
                }

                public record HealthReport(long total, Map<String, Long> byStatus, List<String> brokenCodes) {
                }

                private final LinkHealthRepository healthRepo;
                private final LinkHealthChecker checker;
                private final UrlService urlService;

                public LinkHealthController(LinkHealthRepository healthRepo, LinkHealthChecker checker, UrlService urlService) {
                    this.healthRepo = healthRepo;
                    this.checker = checker;
                    this.urlService = urlService;
                }

                @GetMapping("/urls/{code}/health")
                public Mono<LinkHealthResponse> health(@PathVariable String code) {
                    return urlService.findOrThrow(code) // 404 for unknown codes
                            .flatMap(u -> healthRepo.findByCode(code)
                                    .map(LinkHealthResponse::of)
                                    .defaultIfEmpty(LinkHealthResponse.unchecked(code)));
                }

                @PostMapping("/urls/{code}/health/check")
                public Mono<LinkHealthResponse> checkNow(@PathVariable String code) {
                    return urlService.findOrThrow(code).flatMap(checker::probe).map(LinkHealthResponse::of);
                }

                @GetMapping("/link-health/report")
                public Mono<HealthReport> report() {
                    return healthRepo.findAll().collectList().map(all -> {
                        Map<String, Long> byStatus = new TreeMap<>();
                        all.forEach(h -> byStatus.merge(h.getStatus(), 1L, Long::sum));
                        List<String> broken = all.stream()
                                .filter(h -> !LinkHealthClassifier.HEALTHY.equals(h.getStatus())
                                        && !LinkHealthClassifier.SKIPPED.equals(h.getStatus()))
                                .map(LinkHealth::getCode)
                                .toList();
                        return new HealthReport(all.size(), new LinkedHashMap<>(byStatus), broken);
                    });
                }
            }
            """;

    static String classifierTest(boolean guard) {
        String guardTest = !guard ? "" : """

                    // Verifies LH-AC1 (SSRF guard from design review)
                    @Test
                    void privateAndLocalHostsAreNeverProbed() {
                        assertThat(LinkHealthClassifier.isPrivateOrLocalHost("localhost")).isTrue();
                        assertThat(LinkHealthClassifier.isPrivateOrLocalHost("169.254.169.254")).isTrue();
                        assertThat(LinkHealthClassifier.isPrivateOrLocalHost("10.1.2.3")).isTrue();
                        assertThat(LinkHealthClassifier.isPrivateOrLocalHost("[::1]")).isTrue();
                        assertThat(LinkHealthClassifier.isPrivateOrLocalHost("example.com")).isFalse();
                        assertThat(LinkHealthClassifier.isPrivateOrLocalHost("8.8.8.8")).isFalse();
                    }
                """;
        return """
                package com.example.urlshortener.linkhealth;

                import org.junit.jupiter.api.Test;

                import java.net.ConnectException;

                import static org.assertj.core.api.Assertions.assertThat;

                class LinkHealthClassifierTest {

                    // Verifies LH-AC1
                    @Test
                    void classifiesHttpStatuses() {
                        assertThat(LinkHealthClassifier.classify(200, null)).isEqualTo("HEALTHY");
                        assertThat(LinkHealthClassifier.classify(301, null)).isEqualTo("HEALTHY");
                        assertThat(LinkHealthClassifier.classify(405, null)).isEqualTo("HEALTHY");
                        assertThat(LinkHealthClassifier.classify(403, null)).isEqualTo("HEALTHY");
                        assertThat(LinkHealthClassifier.classify(404, null)).isEqualTo("BROKEN");
                        assertThat(LinkHealthClassifier.classify(503, null)).isEqualTo("BROKEN");
                    }

                    // Verifies LH-AC1
                    @Test
                    void networkErrorsAreUnreachable() {
                        assertThat(LinkHealthClassifier.classify(null, new ConnectException("refused"))).isEqualTo("UNREACHABLE");
                        assertThat(LinkHealthClassifier.classify(null, null)).isEqualTo("UNREACHABLE");
                    }
                """ + guardTest + "}\n";
    }

    static String apiTest(boolean guard) {
        String expected = guard ? "SKIPPED" : "UNREACHABLE";
        return """
                package com.example.urlshortener.linkhealth;

                import org.junit.jupiter.api.Test;
                import org.springframework.beans.factory.annotation.Autowired;
                import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
                import org.springframework.boot.test.context.SpringBootTest;
                import org.springframework.http.MediaType;
                import org.springframework.test.web.reactive.server.WebTestClient;

                import java.util.Map;

                @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
                        properties = {"app.rate-limit.enabled=false", "app.link-health.enabled=false"})
                @AutoConfigureWebTestClient
                class LinkHealthApiIntegrationTest {

                    @Autowired
                    WebTestClient client;

                    private void create(String alias, String url) {
                        client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON)
                                .bodyValue(Map.of("url", url, "customAlias", alias))
                                .exchange().expectStatus().isCreated();
                    }

                    // Verifies LH-AC2
                    @Test
                    void neverProbedLinkIsUnchecked() {
                        create("lh-unchecked", "https://example.com/never-probed");
                        client.get().uri("/api/v1/urls/lh-unchecked/health").exchange()
                                .expectStatus().isOk()
                                .expectBody().jsonPath("$.status").isEqualTo("UNCHECKED");
                    }

                    // Verifies LH-AC3
                    @Test
                    void onDemandCheckRecordsResult() {
                        // Port 1 on localhost is closed: no external network needed for this test.
                        create("lh-ondemand", "http://localhost:1/nothing-here");
                        client.post().uri("/api/v1/urls/lh-ondemand/health/check").exchange()
                                .expectStatus().isOk()
                                .expectBody().jsonPath("$.status").isEqualTo("%s");
                        client.get().uri("/api/v1/urls/lh-ondemand/health").exchange()
                                .expectBody().jsonPath("$.status").isEqualTo("%s");
                    }

                    // Verifies LH-AC4
                    @Test
                    void reportReturnsTotals() {
                        client.get().uri("/api/v1/link-health/report").exchange()
                                .expectStatus().isOk()
                                .expectBody().jsonPath("$.total").isNumber().jsonPath("$.byStatus").exists();
                    }

                    @Test
                    void unknownCodeIs404() {
                        client.get().uri("/api/v1/urls/lh-missing/health").exchange().expectStatus().isNotFound();
                    }
                }
                """.formatted(expected, expected);
    }

    static String doc(boolean guard) {
        return """
                # Link health monitoring

                Short links rot when their destinations disappear. The link health checker probes each active
                link's destination with an HTTP `HEAD` request and records the latest result.

                | Endpoint | Description |
                |---|---|
                | `GET /api/v1/urls/{code}/health` | Latest result for one link (`UNCHECKED` when never probed) |
                | `POST /api/v1/urls/{code}/health/check` | Probe now and return the result |
                | `GET /api/v1/link-health/report` | Totals per status and the list of non-healthy codes |

                Statuses: `HEALTHY` (2xx/3xx, or 401/403/405/429: reachable), `BROKEN` (other 4xx/5xx),
                `UNREACHABLE` (DNS/connect/timeout)%s.

                ## Configuration

                ```yaml
                app:
                  link-health:
                    enabled: true      # set false to disable the background job
                    interval: 15m
                    batch-size: 200
                    timeout: 5s
                ```

                ## Design notes

                * Runs off the redirect path; probe failures never affect redirects.
                * Redirects are not followed; concurrency is bounded to 4 in-flight probes.
                %s
                """.formatted(guard ? ", `SKIPPED` (private/local address, never probed)" : "",
                guard ? "* SSRF guard: literal private, loopback and link-local addresses are never requested."
                        : "* Note: destinations are requested server-side; see risk R-LH-1 (SSRF).");
    }

    static final String README = """

            ## Link health monitoring

            Destinations are probed in the background (HEAD, 15 min). See `docs/features/link-health.md`.
            `GET /api/v1/urls/{code}/health`, `POST /api/v1/urls/{code}/health/check`, `GET /api/v1/link-health/report`.
            """;
}
