# Impact analysis

**Risk:** HIGH · schema change: true · public API change: true · feasible: true

## MAX_CLICKS

- Impacted: [ShortUrl, Dtos, UrlService, ClickEventBuffer, RedirectController]
- Dependents (blast radius): [AnalyticsService, ShortUrlRepository, UrlController, ClickBufferHealthIndicator]
- API changes: [CHANGED POST /api/v1/urls: optional field maxClicks, CHANGED PATCH /api/v1/urls/{code}: optional field maxClicks, CHANGED UrlResponse: new field maxClicks, CHANGED GET /{code}: 410 when click limit reached]
- Expected policy action: REQUIRE_APPROVAL
- Call sites to update:
  - src/main/java/com/example/urlshortener/service/UrlService.java:246  `new UrlResponse(`
  - src/main/java/com/example/urlshortener/service/UrlService.java:116  `new Prepared(`
  - src/main/java/com/example/urlshortener/service/UrlService.java:221  `redirectCache.put(`

## Data flows touched

- RedirectController → UrlService → ShortUrl
- UrlController → AnalyticsService → ShortUrl
- RedirectController → UrlService → ClickEventRepository → [click_event]
- RedirectController → UrlService → ShortUrlRepository → [short_url]
- UrlController → UrlService → ClickEventRepository → [click_event]
- UrlController → UrlService → ShortUrlRepository → [short_url]
- RedirectController → ClickEventBuffer → ClickEventRepository → [click_event]
- RedirectController → ClickEventBuffer → ShortUrlRepository → [short_url]

## Files

- Modified: [src/main/resources/schema.sql, src/main/java/com/example/urlshortener/domain/ShortUrl.java, src/main/java/com/example/urlshortener/dto/Dtos.java, src/main/java/com/example/urlshortener/service/UrlService.java, README.md]
- Created: [src/test/java/com/example/urlshortener/MaxClicksIntegrationTest.java]
