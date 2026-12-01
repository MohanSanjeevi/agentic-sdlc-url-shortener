# Impact analysis

**Risk:** MEDIUM · schema change: false · public API change: false · feasible: true

## SSRF_GUARD

- Impacted: [UrlValidator, UrlService]
- Dependents (blast radius): [AnalyticsService, RedirectController, UrlController]
- API changes: [BEHAVIOUR: POST/PATCH reject private destinations with 400]
- Expected policy action: ALLOW
- Call sites to update:
  - src/main/java/com/example/urlshortener/service/UrlService.java:92  `urlValidator.normalize(`
  - src/main/java/com/example/urlshortener/service/UrlService.java:180  `urlValidator.normalize(`

## TRUSTED_PROXY

- Impacted: [ClientInfo, RateLimitFilter, ClickEventBuffer, AppProperties]
- Dependents (blast radius): [ClickBufferHealthIndicator, RedirectController, AnalyticsService, UrlService, CodeGenerator, UrlValidator, UrlController]
- API changes: [BEHAVIOUR: X-Forwarded-For ignored unless app.trusted-proxies lists the peer]
- Expected policy action: REQUIRE_APPROVAL
- Call sites to update:
  - src/main/java/com/example/urlshortener/analytics/ClickEventBuffer.java:95  `ClientInfo.clientIp(`
  - src/main/java/com/example/urlshortener/web/RateLimitFilter.java:67  `ClientInfo.clientIp(`

## NEGATIVE_CACHE

- Impacted: [UrlService]
- Dependents (blast radius): [AnalyticsService, RedirectController, UrlController]
- API changes: [NEW METRIC cache.gets{cache=missCache}]
- Expected policy action: ALLOW
- Call sites to update:
  - src/main/java/com/example/urlshortener/service/UrlService.java:218  `redirectCache.getIfPresent(`
  - src/main/java/com/example/urlshortener/service/UrlService.java:85  `createdCounter.increment(`

## Data flows touched

- RedirectController → UrlService → UrlValidator
- UrlController → UrlService → UrlValidator
- RedirectController → UrlService → ClickEventRepository → [click_event]
- RedirectController → UrlService → ShortUrlRepository → [short_url]
- UrlController → UrlService → ClickEventRepository → [click_event]
- UrlController → UrlService → ShortUrlRepository → [short_url]
- RateLimitFilter → ClientInfo
- RedirectController → ClickEventBuffer → ClientInfo
- RateLimitFilter
- RedirectController → ClickEventBuffer → ClickEventRepository → [click_event]
- RedirectController → ClickEventBuffer → ShortUrlRepository → [short_url]
- RateLimitFilter → AppProperties
- RedirectController → AppProperties
- UrlController → AnalyticsService → AppProperties

## Files

- Modified: [src/main/java/com/example/urlshortener/util/UrlValidator.java, README.md, src/main/java/com/example/urlshortener/config/AppProperties.java, src/main/resources/application.yml, src/main/java/com/example/urlshortener/util/ClientInfo.java, src/main/java/com/example/urlshortener/web/RateLimitFilter.java, src/main/java/com/example/urlshortener/analytics/ClickEventBuffer.java, src/main/java/com/example/urlshortener/service/UrlService.java]
- Created: [src/test/java/com/example/urlshortener/util/UrlValidatorSsrfTest.java, src/test/java/com/example/urlshortener/util/ClientIpResolutionTest.java, src/test/java/com/example/urlshortener/web/RateLimitSpoofingIntegrationTest.java, src/test/java/com/example/urlshortener/NegativeCacheIntegrationTest.java]
