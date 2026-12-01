package com.example.sdlc.playbook;

import com.example.sdlc.playbook.Recipe.Ac;
import com.example.sdlc.playbook.Recipe.Adr;
import com.example.sdlc.playbook.Recipe.Kind;
import com.example.sdlc.playbook.Recipe.Risk;
import com.example.sdlc.playbook.Recipe.Task;
import com.example.sdlc.workspace.FileChange;

import java.util.List;

/** Recipes reached through the AMBIGUOUS scenario ("more secure and faster"): bug fix, hardening, performance. */
final class SecurityAndPerfRecipes {

    private SecurityAndPerfRecipes() {
    }

    static final String M = "src/main/java/com/example/urlshortener/";
    static final String T = "src/test/java/com/example/urlshortener/";

    // =====================================================================================================
    // TRUSTED_PROXY: bug fix - X-Forwarded-For is trusted from anyone (rate-limit bypass, analytics spoofing)
    // =====================================================================================================

    static final String CLIENT_INFO = M + "util/ClientInfo.java";
    static final String RATE_LIMIT = M + "web/RateLimitFilter.java";
    static final String CLICK_BUFFER = M + "analytics/ClickEventBuffer.java";
    static final String PROPS = M + "config/AppProperties.java";
    static final String YML = "src/main/resources/application.yml";

    static final String OLD_CLIENT_IP = """
                public static String clientIp(ServerHttpRequest request) {
                    String xff = request.getHeaders().getFirst("X-Forwarded-For");
                    if (xff != null && !xff.isBlank()) {
                        return xff.split(",")[0].trim();
                    }
                    String realIp = request.getHeaders().getFirst("X-Real-IP");
                    if (realIp != null && !realIp.isBlank()) {
                        return realIp.trim();
                    }
                    InetSocketAddress remote = request.getRemoteAddress();
                    if (remote != null && remote.getAddress() != null) {
                        return remote.getAddress().getHostAddress();
                    }
                    return "unknown";
                }
            """;

    static final String NEW_CLIENT_IP = """
                /**
                 * Secure default: forwarding headers are ignored because any client can forge them.
                 * Use {@link #clientIp(ServerHttpRequest, Set)} with the load balancer addresses.
                 */
                public static String clientIp(ServerHttpRequest request) {
                    return clientIp(request, Set.of());
                }

                /**
                 * X-Forwarded-For / X-Real-IP are honoured only when the TCP peer is a trusted proxy. The client is
                 * the right-most hop that is not a trusted proxy (left-most entries are client-controlled).
                 */
                public static String clientIp(ServerHttpRequest request, Set<String> trustedProxies) {
                    String peer = peerIp(request);
                    if (!trustedProxies.contains(peer)) {
                        return peer;
                    }
                    String xff = request.getHeaders().getFirst("X-Forwarded-For");
                    if (xff != null && !xff.isBlank()) {
                        String[] hops = xff.split(",");
                        for (int i = hops.length - 1; i >= 0; i--) {
                            String hop = hops[i].trim();
                            if (!hop.isEmpty() && !trustedProxies.contains(hop)) {
                                return hop;
                            }
                        }
                    }
                    String realIp = request.getHeaders().getFirst("X-Real-IP");
                    if (realIp != null && !realIp.isBlank()) {
                        return realIp.trim();
                    }
                    return peer;
                }

                private static String peerIp(ServerHttpRequest request) {
                    InetSocketAddress remote = request.getRemoteAddress();
                    if (remote != null && remote.getAddress() != null) {
                        return remote.getAddress().getHostAddress();
                    }
                    return "unknown";
                }
            """;

    static Recipe trustedProxy() {
        String setTrusted = "        this.trustedProxies = props.trustedProxies() == null ? java.util.Set.of()\n"
                + "                : java.util.Set.copyOf(props.trustedProxies());\n";
        return new Recipe(
                "TRUSTED_PROXY",
                "Fix: client IP spoofing via X-Forwarded-For (rate-limit bypass, analytics poisoning)",
                "BROWNFIELD",
                List.of("x-forwarded-for", "spoof", "trusted proxy", "rate limit bypass", "rate-limit bypass", "client ip"),
                "ClientInfo.clientIp() trusts X-Forwarded-For from any caller. An attacker rotating the header gets a fresh "
                        + "rate-limit bucket per request and can inflate unique-visitor analytics. Only trust forwarding headers "
                        + "from configured proxies.",
                List.of("New config app.trusted-proxies (list of proxy IPs; default empty = never trust headers)",
                        "Rate limiting and click analytics use the trusted-proxy aware resolver"),
                List.of("Secure by default", "No behaviour change for deployments that configure their load balancer IPs"),
                List.of(new Ac("TP-AC1", "A spoofed X-Forwarded-For from an untrusted peer is ignored"),
                        new Ac("TP-AC2", "Behind a trusted proxy, the right-most untrusted X-Forwarded-For hop is used"),
                        new Ac("TP-AC3", "Rotating X-Forwarded-For values no longer bypasses the write rate limit")),
                List.of(CLIENT_INFO, RATE_LIMIT, CLICK_BUFFER, PROPS, YML),
                List.of("ClientInfo.clientIp(", "new AppProperties("),
                false,
                List.of("BEHAVIOUR: X-Forwarded-For ignored unless app.trusted-proxies lists the peer"),
                List.of("util.ClientInfo (trusted-proxy aware resolution)", "config.AppProperties (+trustedProxies)",
                        "web.RateLimitFilter / analytics.ClickEventBuffer (callers)"),
                List.of(new Adr("ADR-TP-1", "Allow-list of proxy IPs instead of 'trust first hop'",
                        "Header-based client IP is only meaningful when set by infrastructure we control.",
                        List.of("A: keep trusting XFF (status quo, exploitable)", "B: never trust XFF (breaks behind LB)",
                                "C: trust XFF only from configured proxy IPs, take right-most untrusted hop"),
                        "C, with an empty default (secure by default)",
                        "Deployments behind a load balancer must set app.trusted-proxies, otherwise all clients share the LB IP bucket.")),
                List.of(new Risk("R-TP-1", "Behind an LB without config, all users share one rate-limit bucket", "MEDIUM", "MEDIUM",
                        "Release note + config documented; health of 429 rate monitored after deploy")),
                List.of(
                        new Task("TP-T1", "Config: trusted proxies", Kind.IMPL, List.of(PROPS, YML), List.of(), List.of("TP-AC2"),
                                p -> List.of(
                                        FileChange.replace(PROPS, "        @DefaultValue Analytics analytics) {",
                                                "        @DefaultValue Analytics analytics,\n        java.util.List<String> trustedProxies) {"),
                                        FileChange.replace(YML, "\napp:\n",
                                                "\napp:\n  # Load balancer / reverse proxy IPs allowed to set X-Forwarded-For. Empty = never trust it.\n  trusted-proxies: []\n"))),
                        new Task("TP-T2", "Resolver: trusted-proxy aware clientIp", Kind.IMPL, List.of(CLIENT_INFO), List.of(),
                                List.of("TP-AC1", "TP-AC2"), p -> List.of(
                                FileChange.insertAfter(CLIENT_INFO, "import java.util.Locale;\n", "import java.util.Set;\n"),
                                FileChange.replace(CLIENT_INFO, OLD_CLIENT_IP, NEW_CLIENT_IP))),
                        new Task("TP-T3", "Callers: rate limiter + analytics", Kind.IMPL, List.of(RATE_LIMIT, CLICK_BUFFER),
                                List.of("TP-T1", "TP-T2"), List.of("TP-AC3"), p -> List.of(
                                FileChange.insertAfter(RATE_LIMIT, "    private final AppProperties.RateLimit cfg;\n",
                                        "    private final java.util.Set<String> trustedProxies;\n"),
                                FileChange.insertAfter(RATE_LIMIT, "        this.cfg = props.rateLimit();\n", setTrusted),
                                FileChange.replace(RATE_LIMIT, "ClientInfo.clientIp(exchange.getRequest())",
                                        "ClientInfo.clientIp(exchange.getRequest(), trustedProxies)"),
                                FileChange.insertAfter(CLICK_BUFFER, "    private final AppProperties.Analytics cfg;\n",
                                        "    private final java.util.Set<String> trustedProxies;\n"),
                                FileChange.insertAfter(CLICK_BUFFER, "        this.cfg = props.analytics();\n", setTrusted),
                                FileChange.replace(CLICK_BUFFER, "ClientInfo.clientIp(request)",
                                        "ClientInfo.clientIp(request, trustedProxies)"))),
                        new Task("TP-T4", "Tests", Kind.TEST, List.of(T + "util/ClientIpResolutionTest.java",
                                T + "web/RateLimitSpoofingIntegrationTest.java"), List.of(), List.of("TP-AC1", "TP-AC2", "TP-AC3"),
                                p -> List.of(FileChange.create(T + "util/ClientIpResolutionTest.java", TP_UNIT),
                                        FileChange.create(T + "web/RateLimitSpoofingIntegrationTest.java", TP_IT))),
                        new Task("TP-T5", "Docs", Kind.DOC, List.of("README.md"), List.of(), List.of(), p -> List.of(
                                FileChange.append("README.md", """

                                        ## Running behind a load balancer

                                        `X-Forwarded-For` is ignored unless the TCP peer is listed in `app.trusted-proxies`
                                        (secure default: empty). Set it to your load balancer IPs so rate limiting and analytics
                                        see real client addresses.
                                        """)))),
                List.of("The deployment knows its load balancer IPs"),
                List.of("CIDR ranges in app.trusted-proxies (exact IPs only in this iteration)"));
    }

    static final String TP_UNIT = """
            package com.example.urlshortener.util;

            import org.junit.jupiter.api.Test;
            import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

            import java.net.InetSocketAddress;
            import java.util.Set;

            import static org.assertj.core.api.Assertions.assertThat;

            class ClientIpResolutionTest {

                private static MockServerHttpRequest request(String peer, String xff) {
                    MockServerHttpRequest.BaseBuilder<?> b = MockServerHttpRequest.get("/abc")
                            .remoteAddress(new InetSocketAddress(peer, 40000));
                    if (xff != null) {
                        b.header("X-Forwarded-For", xff);
                    }
                    return b.build();
                }

                // Verifies TP-AC1
                @Test
                void spoofedHeaderFromUntrustedPeerIsIgnored() {
                    assertThat(ClientInfo.clientIp(request("203.0.113.9", "1.2.3.4"), Set.of("10.0.0.1")))
                            .isEqualTo("203.0.113.9");
                    assertThat(ClientInfo.clientIp(request("203.0.113.9", "1.2.3.4"))).isEqualTo("203.0.113.9");
                }

                // Verifies TP-AC2
                @Test
                void rightMostUntrustedHopIsUsedBehindTrustedProxy() {
                    assertThat(ClientInfo.clientIp(request("10.0.0.1", "1.2.3.4, 198.51.100.7"), Set.of("10.0.0.1")))
                            .isEqualTo("198.51.100.7");
                }
            }
            """;

    static final String TP_IT = """
            package com.example.urlshortener.web;

            import org.junit.jupiter.api.Test;
            import org.springframework.beans.factory.annotation.Autowired;
            import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
            import org.springframework.boot.test.context.SpringBootTest;
            import org.springframework.http.MediaType;
            import org.springframework.test.web.reactive.server.WebTestClient;

            import java.util.Map;

            @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
                    properties = {"app.rate-limit.write-per-minute=3", "app.link-health.enabled=false"})
            @AutoConfigureWebTestClient
            class RateLimitSpoofingIntegrationTest {

                @Autowired
                WebTestClient client;

                // Verifies TP-AC3
                @Test
                void rotatingForwardedForDoesNotBypassRateLimit() {
                    for (int i = 0; i < 3; i++) {
                        post("198.51.100." + i).expectStatus().isCreated();
                    }
                    post("198.51.100.99").expectStatus().isEqualTo(429);
                }

                private WebTestClient.ResponseSpec post(String spoofedIp) {
                    return client.post().uri("/api/v1/urls")
                            .header("X-Forwarded-For", spoofedIp)
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("url", "https://example.com/spoof"))
                            .exchange();
                }
            }
            """;

    // =====================================================================================================
    // SSRF_GUARD: hardening - refuse to shorten private / loopback / metadata addresses
    // =====================================================================================================

    static final String VALIDATOR = M + "util/UrlValidator.java";

    static Recipe ssrfGuard() {
        return new Recipe(
                "SSRF_GUARD",
                "Block shortening of private, loopback and cloud-metadata addresses",
                "BROWNFIELD",
                List.of("private network", "ssrf", "internal address", "private ip", "metadata endpoint", "metadata address",
                        "private address"),
                "Short links pointing at internal addresses (e.g. 169.254.169.254, 10.x, localhost) turn the shortener into "
                        + "a phishing/pivot helper and are a precondition for SSRF in any server-side fetch (e.g. link previews).",
                List.of("Reject URLs whose host is a literal private, loopback, link-local or CGNAT address, or localhost/*.local/*.internal"),
                List.of("No DNS resolution at validation time (no latency, no DNS probing)"),
                List.of(new Ac("SG-AC1", "Private, loopback, link-local and metadata hosts are classified as private"),
                        new Ac("SG-AC2", "Public hosts and IPs are allowed"),
                        new Ac("SG-AC3", "POST /api/v1/urls with http://169.254.169.254/... returns 400")),
                List.of(VALIDATOR, M + "service/UrlService.java"),
                List.of("urlValidator.normalize("),
                false,
                List.of("BEHAVIOUR: POST/PATCH reject private destinations with 400"),
                List.of("util.UrlValidator (+isPrivateOrLocalHost)"),
                List.of(new Adr("ADR-SG-1", "Literal-address check without DNS resolution",
                        "Resolving at validation time adds latency and is still vulnerable to DNS rebinding.",
                        List.of("A: resolve DNS and check every A/AAAA record", "B: literal check only"),
                        "B for this iteration; A is required for any future server-side fetch feature",
                        "Hostnames that resolve to private IPs are not blocked (documented limitation).")),
                List.of(new Risk("R-SG-1", "Existing links to internal hosts keep working", "LOW", "LOW",
                        "Validation applies to new/updated links; a one-off report query can list existing ones")),
                List.of(
                        new Task("SG-T1", "Validator: private host guard", Kind.IMPL, List.of(VALIDATOR), List.of(),
                                List.of("SG-AC1", "SG-AC2", "SG-AC3"), p -> List.of(
                                FileChange.insertBefore(VALIDATOR,
                                        "        // Prevent redirect loops: never shorten a link that points back at this service.\n",
                                        "        if (isPrivateOrLocalHost(host)) {\n"
                                                + "            throw ApiException.badRequest(\"URLs pointing to private, loopback or link-local addresses are not allowed\");\n"
                                                + "        }\n"),
                                FileChange.insertAfter(VALIDATOR, "        return trimmed;\n    }\n", GUARD_METHOD))),
                        new Task("SG-T2", "Tests", Kind.TEST, List.of(T + "util/UrlValidatorSsrfTest.java"), List.of(),
                                List.of("SG-AC1", "SG-AC2", "SG-AC3"), p -> List.of(
                                FileChange.create(T + "util/UrlValidatorSsrfTest.java", SG_TEST))),
                        new Task("SG-T3", "Docs", Kind.DOC, List.of("README.md"), List.of(), List.of(), p -> List.of(
                                FileChange.append("README.md", """

                                        ## Destination policy

                                        URLs whose host is a literal private, loopback, link-local or CGNAT address (or `localhost`,
                                        `*.local`, `*.internal`) are rejected with `400`. DNS is not resolved (see ADR-SG-1).
                                        """)))),
                List.of("No legitimate use case shortens internal addresses"),
                List.of("DNS-resolving validation", "Re-validation of existing links"));
    }

    static final String GUARD_METHOD = """

                /** Literal-address check only: no DNS lookup is made (see ADR-SG-1). */
                public static boolean isPrivateOrLocalHost(String host) {
                    String h = host.toLowerCase(Locale.ROOT);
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
                        return a == 10 || a == 127 || a == 0
                                || (a == 169 && b == 254)
                                || (a == 172 && b >= 16 && b <= 31)
                                || (a == 192 && b == 168)
                                || (a == 100 && b >= 64 && b <= 127);
                    }
                    if (h.contains(":")) {
                        return h.equals("::1") || h.equals("::") || h.startsWith("fc") || h.startsWith("fd")
                                || h.startsWith("fe80") || h.startsWith("::ffff:");
                    }
                    return false;
                }
            """;

    static final String SG_TEST = """
            package com.example.urlshortener.util;

            import org.junit.jupiter.api.Test;
            import org.springframework.beans.factory.annotation.Autowired;
            import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
            import org.springframework.boot.test.context.SpringBootTest;
            import org.springframework.http.MediaType;
            import org.springframework.test.web.reactive.server.WebTestClient;

            import java.util.Map;

            import static org.assertj.core.api.Assertions.assertThat;

            @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
                    properties = {"app.rate-limit.enabled=false", "app.link-health.enabled=false"})
            @AutoConfigureWebTestClient
            class UrlValidatorSsrfTest {

                @Autowired
                WebTestClient client;

                // Verifies SG-AC1
                @Test
                void privateHostsAreDetected() {
                    for (String h : new String[]{"localhost", "127.0.0.1", "10.0.0.8", "172.16.4.4", "192.168.1.1",
                            "169.254.169.254", "100.64.0.1", "[::1]", "db.internal", "printer.local"}) {
                        assertThat(UrlValidator.isPrivateOrLocalHost(h)).as(h).isTrue();
                    }
                }

                // Verifies SG-AC2
                @Test
                void publicHostsAreAllowed() {
                    for (String h : new String[]{"example.com", "8.8.8.8", "172.32.0.1", "spring.io"}) {
                        assertThat(UrlValidator.isPrivateOrLocalHost(h)).as(h).isFalse();
                    }
                }

                // Verifies SG-AC3
                @Test
                void apiRejectsMetadataAddress() {
                    client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("url", "http://169.254.169.254/latest/meta-data/"))
                            .exchange().expectStatus().isBadRequest();
                }
            }
            """;

    // =====================================================================================================
    // NEGATIVE_CACHE: performance - unknown codes (bots/scanners) hit the DB on every request
    // =====================================================================================================

    static final String SERVICE = M + "service/UrlService.java";

    static Recipe negativeCache() {
        return new Recipe(
                "NEGATIVE_CACHE",
                "Negative cache for unknown short codes",
                "BROWNFIELD",
                List.of("negative cache", "unknown codes", "cache misses", "404 storm", "scanner traffic"),
                "Every request for a non-existent code (bots, scanners, typos) currently costs a database query. "
                        + "Cache misses briefly so repeated unknown codes are answered from memory.",
                List.of("Unknown codes are remembered for 30s and answered 404 without a DB query",
                        "Creating a link immediately invalidates a cached miss for its code"),
                List.of("Redirect p99 latency target < 50 ms under scanner traffic (to be confirmed by load test)",
                        "Bounded memory (same max size as the redirect cache)"),
                List.of(new Ac("NC-AC1", "A code that 404'd and is then created redirects immediately (no stale miss)"),
                        new Ac("NC-AC2", "Repeated requests for an unknown code are served from the miss cache (cache hit metric > 0)")),
                List.of(SERVICE),
                List.of("redirectCache.getIfPresent(", "createdCounter.increment("),
                false,
                List.of("NEW METRIC cache.gets{cache=missCache}"),
                List.of("service.UrlService (+missCache, invalidation on create)"),
                List.of(new Adr("ADR-NC-1", "In-process negative cache with short TTL and invalidate-on-create",
                        "Misses are cheap to remember but must never hide a newly created link.",
                        List.of("A: no negative caching", "B: Caffeine miss cache, 30s TTL, invalidated on create",
                                "C: Bloom filter of existing codes"),
                        "B: simplest correct option for a single instance",
                        "Multi-instance: a miss cached on node B may hide a link created on node A for up to 30s (TTL bound). "
                                + "Move to a shared cache / pub-sub invalidation when scaling out.")),
                List.of(new Risk("R-NC-1", "Stale miss across instances for up to 30s after creation", "MEDIUM", "LOW",
                        "TTL bounded; documented; shared-cache invalidation when scaling out")),
                List.of(
                        new Task("NC-T1", "Service: miss cache", Kind.IMPL, List.of(SERVICE), List.of(),
                                List.of("NC-AC1", "NC-AC2"), p -> List.of(
                                FileChange.insertAfter(SERVICE, "    private final Cache<String, ShortUrl> redirectCache;\n",
                                        "    /** Short-lived cache of unknown codes: absorbs scanners without hitting the database. */\n"
                                                + "    private final Cache<String, Boolean> missCache;\n"),
                                FileChange.insertAfter(SERVICE, "        CaffeineCacheMetrics.monitor(registry, redirectCache, \"redirectCache\");\n",
                                        "        this.missCache = Caffeine.newBuilder()\n"
                                                + "                .maximumSize(props.cache().maxSize())\n"
                                                + "                .expireAfterWrite(Duration.ofSeconds(30))\n"
                                                + "                .recordStats()\n"
                                                + "                .build();\n"
                                                + "        CaffeineCacheMetrics.monitor(registry, missCache, \"missCache\");\n"),
                                FileChange.insertAfter(SERVICE, "                    createdCounter.increment();\n",
                                        "                    missCache.invalidate(saved.getCode());\n"),
                                FileChange.insertBefore(SERVICE, "        ShortUrl cached = redirectCache.getIfPresent(code);\n",
                                        "        if (missCache.getIfPresent(code) != null) {\n"
                                                + "            return Mono.error(ApiException.notFound(code));\n"
                                                + "        }\n"),
                                FileChange.replace(SERVICE, "        return source\n                .switchIfEmpty(Mono.error(() -> ApiException.notFound(code)))\n",
                                        "        return source\n"
                                                + "                .switchIfEmpty(Mono.error(() -> {\n"
                                                + "                    missCache.put(code, Boolean.TRUE);\n"
                                                + "                    return ApiException.notFound(code);\n"
                                                + "                }))\n"))),
                        new Task("NC-T2", "Tests", Kind.TEST, List.of(T + "NegativeCacheIntegrationTest.java"), List.of(),
                                List.of("NC-AC1", "NC-AC2"), p -> List.of(
                                FileChange.create(T + "NegativeCacheIntegrationTest.java", NC_TEST))),
                        new Task("NC-T3", "Docs", Kind.DOC, List.of("README.md"), List.of(), List.of(), p -> List.of(
                                FileChange.append("README.md", """

                                        ## Negative cache

                                        Unknown codes are remembered for 30 s (`cache.gets{cache=missCache}`) so scanners do not hit
                                        the database. Creating a link invalidates the cached miss immediately on that instance.
                                        """)))),
                List.of("Single application instance (or tolerance of a 30s cross-instance window)"),
                List.of("Distributed cache invalidation"));
    }

    static final String NC_TEST = """
            package com.example.urlshortener;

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
            class NegativeCacheIntegrationTest {

                @Autowired
                WebTestClient client;

                // Verifies NC-AC1
                @Test
                void creatingALinkInvalidatesTheCachedMiss() {
                    client.get().uri("/nc-later").exchange().expectStatus().isNotFound();
                    client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("url", "https://example.com/later", "customAlias", "nc-later"))
                            .exchange().expectStatus().isCreated();
                    client.get().uri("/nc-later").exchange().expectStatus().isFound();
                }

                // Verifies NC-AC2
                @Test
                void repeatedMissesAreServedFromCache() {
                    client.get().uri("/nc-ghost").exchange().expectStatus().isNotFound();
                    client.get().uri("/nc-ghost").exchange().expectStatus().isNotFound();
                    client.get().uri("/actuator/metrics/cache.gets?tag=cache:missCache&tag=result:hit").exchange()
                            .expectStatus().isOk()
                            .expectBody().jsonPath("$.measurements[0].value").value(v -> {
                                if (((Number) v).doubleValue() < 1) {
                                    throw new AssertionError("expected at least one miss-cache hit");
                                }
                            });
                }
            }
            """;
}
