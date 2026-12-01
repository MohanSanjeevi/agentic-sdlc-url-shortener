# Codebase index

21 Java files, 1481 main LOC, 20 types.

## Types

| Type | Role | Depends on |
|---|---|---|
| `UrlShortenerApplication` | config |  |
| `AnalyticsService` | service | AppProperties, ShortUrl, ApiException, UrlService |
| `ClickBufferHealthIndicator` | health | ClickEventBuffer |
| `ClickEventBuffer` | component | AppProperties, ClickEvent, ClickEventRepository, ShortUrlRepository, ClientInfo |
| `AppProperties` | config |  |
| `ClickEvent` | entity |  |
| `ShortUrl` | entity |  |
| `Dtos` | dto |  |
| `ApiException` | util |  |
| `GlobalExceptionHandler` | controller | ApiException |
| `ClickEventRepository` | repository | ClickEvent |
| `ShortUrlRepository` | repository | ShortUrl |
| `UrlService` | service | AppProperties, ShortUrl, ApiException, ClickEventRepository, ShortUrlRepository, CodeGenerator, UrlValidator |
| `ClientInfo` | util |  |
| `CodeGenerator` | component | AppProperties |
| `UrlValidator` | component | AppProperties, ApiException |
| `RateLimitFilter` | filter | AppProperties, ClientInfo |
| `RedirectController` | controller | ClickEventBuffer, AppProperties, UrlService |
| `RequestIdFilter` | filter |  |
| `UrlController` | controller | AnalyticsService, UrlService |

## Endpoints

- `GET /{code:[A-Za-z0-9_-]{3,32}}` → RedirectController.redirect
- `GET /` → RedirectController.home
- `POST /api/v1/urls` → UrlController.create
- `POST /api/v1/urls/bulk` → UrlController.bulkCreate
- `GET /api/v1/urls` → UrlController.list
- `GET /api/v1/urls/{code}` → UrlController.get
- `PATCH /api/v1/urls/{code}` → UrlController.update
- `DELETE /api/v1/urls/{code}` → UrlController.delete
- `GET /api/v1/urls/{code}/analytics` → UrlController.analytics

## Tables

- `short_url` [id, code, original_url, custom_alias, active, created_at, updated_at, expires_at, click_count, last_accessed_at]
- `click_event` [id, code, clicked_at, ip_hash, referrer, browser, os, device_type]
