package com.example.sdlc.playbook;

import com.example.sdlc.playbook.Recipe.Ac;
import com.example.sdlc.playbook.Recipe.Adr;
import com.example.sdlc.playbook.Recipe.Kind;
import com.example.sdlc.playbook.Recipe.Risk;
import com.example.sdlc.playbook.Recipe.Task;
import com.example.sdlc.workspace.FileChange;

import java.util.List;

/** BROWNFIELD: per-link click cap. Cuts across schema, entity, DTOs, service, cache and analytics. */
final class MaxClicksRecipe {

    private MaxClicksRecipe() {
    }

    static final String M = "src/main/java/com/example/urlshortener/";
    static final String ENTITY = M + "domain/ShortUrl.java";
    static final String DTOS = M + "dto/Dtos.java";
    static final String SERVICE = M + "service/UrlService.java";
    static final String SCHEMA = "src/main/resources/schema.sql";

    static Recipe recipe() {
        return new Recipe(
                "MAX_CLICKS",
                "Per-link maximum click limit",
                "BROWNFIELD",
                List.of("max clicks", "maxclicks", "click limit", "maximum number of clicks", "limit clicks",
                        "maximum clicks", "click cap"),
                "Allow a short link to be created (or updated) with an optional maxClicks. Once the link has been "
                        + "followed that many times, further redirects return 410 Gone.",
                List.of("POST /api/v1/urls accepts optional positive maxClicks",
                        "PATCH /api/v1/urls/{code} can set/raise maxClicks",
                        "Responses expose maxClicks",
                        "Redirect returns 410 Gone once clickCount >= maxClicks"),
                List.of("No extra database round-trip for links without a limit (cache path unchanged)",
                        "Backward compatible: existing clients and rows unaffected (column nullable)"),
                List.of(new Ac("MC-AC1", "A link created with maxClicks=1 redirects once and then returns 410"),
                        new Ac("MC-AC2", "maxClicks is returned in the create/get response"),
                        new Ac("MC-AC3", "maxClicks <= 0 is rejected with 400"),
                        new Ac("MC-AC4", "Raising maxClicks via PATCH re-enables an exhausted link")),
                List.of(SCHEMA, ENTITY, DTOS, SERVICE,
                        M + "analytics/ClickEventBuffer.java", M + "web/RedirectController.java"),
                List.of("new UrlResponse(", "new Prepared(", "redirectCache.put(", "new CreateUrlRequest(",
                        "new UpdateUrlRequest("),
                true,
                List.of("CHANGED POST /api/v1/urls: optional field maxClicks",
                        "CHANGED PATCH /api/v1/urls/{code}: optional field maxClicks",
                        "CHANGED UrlResponse: new field maxClicks",
                        "CHANGED GET /{code}: 410 when click limit reached"),
                List.of("domain.ShortUrl (+maxClicks, isClickLimitReached)", "dto.Dtos (request/response fields)",
                        "service.UrlService (prepare/update/resolve/toResponse, cache bypass)", "schema: short_url.max_clicks"),
                List.of(new Adr("ADR-MC-1", "Enforce the limit from the persisted click_count, bypassing the redirect cache for limited links",
                        "Impact analysis found that (a) the redirect cache stores ShortUrl entities whose clickCount is "
                                + "stale, and (b) ClickEventBuffer persists counts asynchronously in batches (flush interval 1s).",
                        List.of("A: check the cached entity (fast, but never sees new clicks: limit never enforced)",
                                "B: synchronous atomic UPDATE ... WHERE click_count < max_clicks on every redirect (exact, adds a write to the hot path)",
                                "C: do not cache limited links; check the DB count, which is eventually consistent within one flush interval"),
                        "C: limited links are read from the database on each redirect; unlimited links keep the cache path",
                        "Limit may be overshot by the clicks of one flush interval under burst load (documented). "
                                + "Unlimited links pay nothing. Option B remains the upgrade path if exactness is required.")),
                List.of(new Risk("R-MC-1", "Overshoot of the limit by up to one flush interval of clicks", "MEDIUM", "LOW",
                                "Documented; option B (atomic conditional update) if exactness becomes a requirement"),
                        new Risk("R-MC-2", "Schema migration on existing data", "LOW", "MEDIUM",
                                "ALTER TABLE ... ADD COLUMN IF NOT EXISTS, nullable, no backfill"),
                        new Risk("R-MC-3", "Public record constructors changed (UrlResponse/requests)", "MEDIUM", "MEDIUM",
                                "Impact analysis enumerates every call site; all updated in the same change set")),
                List.of(
                        new Task("MC-T1", "Schema + entity: max_clicks", Kind.IMPL, List.of(SCHEMA, ENTITY), List.of(),
                                List.of("MC-AC1"), p -> List.of(
                                FileChange.append(SCHEMA, "\nALTER TABLE short_url ADD COLUMN IF NOT EXISTS max_clicks BIGINT;\n"),
                                FileChange.insertAfter(ENTITY, "    @Column(\"last_accessed_at\")\n    private OffsetDateTime lastAccessedAt;\n",
                                        "\n    /** Optional cap on redirects; null means unlimited. */\n    @Column(\"max_clicks\")\n    private Long maxClicks;\n"),
                                FileChange.insertAfter(ENTITY, "        return expiresAt != null && !expiresAt.isAfter(now);\n    }\n",
                                        "\n    /** True once the persisted click count has reached the configured cap. */\n"
                                                + "    public boolean isClickLimitReached() {\n"
                                                + "        return maxClicks != null && clickCount >= maxClicks;\n    }\n"),
                                FileChange.insertAfter(ENTITY,
                                        "    public void setLastAccessedAt(OffsetDateTime lastAccessedAt) { this.lastAccessedAt = lastAccessedAt; }\n",
                                        "    public Long getMaxClicks() { return maxClicks; }\n"
                                                + "    public void setMaxClicks(Long maxClicks) { this.maxClicks = maxClicks; }\n"))),
                        new Task("MC-T2", "API contract: DTO fields", Kind.IMPL, List.of(DTOS), List.of(),
                                List.of("MC-AC2", "MC-AC3"), p -> List.of(
                                FileChange.replace(DTOS, "            OffsetDateTime expiresAt) {\n    }\n\n    public record UpdateUrlRequest(",
                                        "            OffsetDateTime expiresAt,\n\n"
                                                + "            @Positive(message = \"maxClicks must be positive\")\n"
                                                + "            Long maxClicks) {\n    }\n\n    public record UpdateUrlRequest("),
                                FileChange.replace(DTOS, "            Boolean removeExpiry) {",
                                        "            Boolean removeExpiry,\n\n"
                                                + "            @Positive(message = \"maxClicks must be positive\")\n"
                                                + "            Long maxClicks) {"),
                                FileChange.replace(DTOS, "            OffsetDateTime lastAccessedAt) {",
                                        "            OffsetDateTime lastAccessedAt,\n            Long maxClicks) {"))),
                        new Task("MC-T3", "Service: persist, update, enforce, expose", Kind.IMPL, List.of(SERVICE),
                                List.of("MC-T1", "MC-T2"), List.of("MC-AC1", "MC-AC2", "MC-AC4"), p -> List.of(
                                FileChange.replace(SERVICE, "    private record Prepared(String url, String alias, OffsetDateTime expiresAt) {",
                                        "    private record Prepared(String url, String alias, OffsetDateTime expiresAt, Long maxClicks) {"),
                                FileChange.replace(SERVICE, "        return new Prepared(url, alias, expiresAt);",
                                        "        return new Prepared(url, alias, expiresAt, req.maxClicks());"),
                                FileChange.insertAfter(SERVICE, "        u.setExpiresAt(p.expiresAt());\n",
                                        "        u.setMaxClicks(p.maxClicks());\n"),
                                FileChange.insertBefore(SERVICE, "                    u.setUpdatedAt(now());\n                    return urlRepo.save(u);",
                                        "                    if (req.maxClicks() != null) {\n"
                                                + "                        u.setMaxClicks(req.maxClicks());\n"
                                                + "                    }\n"),
                                FileChange.replace(SERVICE, ".doOnNext(u -> redirectCache.put(code, u));",
                                        ".doOnNext(u -> {\n"
                                                + "                    // Click-limited links are never cached: the limit must see the persisted count.\n"
                                                + "                    if (u.getMaxClicks() == null) {\n"
                                                + "                        redirectCache.put(code, u);\n"
                                                + "                    }\n"
                                                + "                });"),
                                FileChange.insertBefore(SERVICE, "                    redirectCounter.increment();\n",
                                        "                    if (u.isClickLimitReached()) {\n"
                                                + "                        return Mono.error(ApiException.gone(\"Short URL '\" + code + \"' has reached its click limit\"));\n"
                                                + "                    }\n"),
                                FileChange.replace(SERVICE, "                u.getLastAccessedAt());",
                                        "                u.getLastAccessedAt(),\n                u.getMaxClicks());"))),
                        new Task("MC-T4", "Integration tests", Kind.TEST,
                                List.of("src/test/java/com/example/urlshortener/MaxClicksIntegrationTest.java"), List.of(),
                                List.of("MC-AC1", "MC-AC2", "MC-AC3", "MC-AC4"), p -> List.of(
                                FileChange.create("src/test/java/com/example/urlshortener/MaxClicksIntegrationTest.java", TEST))),
                        new Task("MC-T5", "Docs", Kind.DOC, List.of("README.md"), List.of(), List.of(), p -> List.of(
                                FileChange.append("README.md", README)))),
                List.of("Eventual consistency of the limit (one flush interval) is acceptable for marketing links"),
                List.of("Per-visitor limits", "Exact (transactional) enforcement"));
    }

    static final String TEST = """
            package com.example.urlshortener;

            import com.example.urlshortener.analytics.ClickEventBuffer;
            import org.junit.jupiter.api.Test;
            import org.springframework.beans.factory.annotation.Autowired;
            import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
            import org.springframework.boot.test.context.SpringBootTest;
            import org.springframework.http.MediaType;
            import org.springframework.test.web.reactive.server.WebTestClient;

            import java.time.Duration;
            import java.util.Map;

            @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
                    properties = "app.rate-limit.enabled=false")
            @AutoConfigureWebTestClient
            class MaxClicksIntegrationTest {

                @Autowired
                WebTestClient client;

                @Autowired
                ClickEventBuffer clickBuffer;

                // Verifies MC-AC1, MC-AC2
                @Test
                void linkStopsRedirectingAfterMaxClicks() {
                    client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("url", "https://example.com/limited", "customAlias", "mc-once", "maxClicks", 1))
                            .exchange().expectStatus().isCreated()
                            .expectBody().jsonPath("$.maxClicks").isEqualTo(1);

                    client.get().uri("/mc-once").exchange().expectStatus().isFound();
                    clickBuffer.flushAll().block(Duration.ofSeconds(5));
                    client.get().uri("/mc-once").exchange().expectStatus().isEqualTo(410);
                }

                // Verifies MC-AC3
                @Test
                void rejectsNonPositiveMaxClicks() {
                    client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("url", "https://example.com/bad", "maxClicks", 0))
                            .exchange().expectStatus().isBadRequest();
                }

                // Verifies MC-AC4
                @Test
                void raisingTheLimitReEnablesTheLink() {
                    client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("url", "https://example.com/raise", "customAlias", "mc-raise", "maxClicks", 1))
                            .exchange().expectStatus().isCreated();
                    client.get().uri("/mc-raise").exchange().expectStatus().isFound();
                    clickBuffer.flushAll().block(Duration.ofSeconds(5));
                    client.get().uri("/mc-raise").exchange().expectStatus().isEqualTo(410);

                    client.patch().uri("/api/v1/urls/mc-raise").contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("maxClicks", 5))
                            .exchange().expectStatus().isOk()
                            .expectBody().jsonPath("$.maxClicks").isEqualTo(5);
                    client.get().uri("/mc-raise").exchange().expectStatus().isFound();
                }
            }
            """;

    static final String README = """

            ## Click limits

            `POST /api/v1/urls` and `PATCH /api/v1/urls/{code}` accept an optional `maxClicks` (> 0). Once a link
            has been followed that many times, `GET /{code}` returns `410 Gone`. Counts are persisted in batches, so
            under bursts the limit may be exceeded by the clicks of one flush interval (ADR-MC-1).
            """;
}
