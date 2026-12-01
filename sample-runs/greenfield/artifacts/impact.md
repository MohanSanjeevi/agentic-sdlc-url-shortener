# Impact analysis

**Risk:** HIGH · schema change: true · public API change: true · feasible: true

## LINK_HEALTH

- Impacted: [ShortUrlRepository, UrlService]
- Dependents (blast radius): [ClickEventBuffer, ClickBufferHealthIndicator, RedirectController, AnalyticsService, UrlController]
- API changes: [NEW GET /api/v1/urls/{code}/health, NEW POST /api/v1/urls/{code}/health/check, NEW GET /api/v1/link-health/report]
- Expected policy action: REQUIRE_APPROVAL
- Call sites to update:
  - src/main/java/com/example/urlshortener/analytics/AnalyticsService.java:38  `findOrThrow(`
  - src/main/java/com/example/urlshortener/service/UrlService.java:156  `findOrThrow(`
  - src/main/java/com/example/urlshortener/service/UrlService.java:177  `findOrThrow(`
  - src/main/java/com/example/urlshortener/service/UrlService.java:239  `findOrThrow(`

## Data flows touched

- RedirectController → ClickEventBuffer → ShortUrlRepository → [short_url]
- UrlController → UrlService → ShortUrlRepository → [short_url]
- RedirectController → UrlService → ClickEventRepository → [click_event]
- RedirectController → UrlService → ShortUrlRepository → [short_url]
- UrlController → UrlService → ClickEventRepository → [click_event]

## Files

- Modified: [src/main/resources/schema.sql, README.md]
- Created: [src/main/java/com/example/urlshortener/linkhealth/LinkHealth.java, src/main/java/com/example/urlshortener/linkhealth/LinkHealthRepository.java, src/main/java/com/example/urlshortener/linkhealth/LinkHealthClassifier.java, src/main/java/com/example/urlshortener/linkhealth/LinkHealthChecker.java, src/main/java/com/example/urlshortener/linkhealth/LinkHealthController.java, src/test/java/com/example/urlshortener/linkhealth/LinkHealthClassifierTest.java, src/test/java/com/example/urlshortener/linkhealth/LinkHealthApiIntegrationTest.java, docs/features/link-health.md]
