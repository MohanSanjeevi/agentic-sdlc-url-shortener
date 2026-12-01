# Design

**Risk level:** HIGH · **Parameters:** {}

## Components

- [MAX_CLICKS] domain.ShortUrl (+maxClicks, isClickLimitReached)
- [MAX_CLICKS] dto.Dtos (request/response fields)
- [MAX_CLICKS] service.UrlService (prepare/update/resolve/toResponse, cache bypass)
- [MAX_CLICKS] schema: short_url.max_clicks

## API / contract changes

- CHANGED POST /api/v1/urls: optional field maxClicks
- CHANGED PATCH /api/v1/urls/{code}: optional field maxClicks
- CHANGED UrlResponse: new field maxClicks
- CHANGED GET /{code}: 410 when click limit reached

## Schema changes

- MAX_CLICKS: additive schema change (see tasks)

## Data flows

- RedirectController → UrlService → ShortUrl
- UrlController → AnalyticsService → ShortUrl
- RedirectController → UrlService → ClickEventRepository → [click_event]
- RedirectController → UrlService → ShortUrlRepository → [short_url]
- UrlController → UrlService → ClickEventRepository → [click_event]
- UrlController → UrlService → ShortUrlRepository → [short_url]
- RedirectController → ClickEventBuffer → ClickEventRepository → [click_event]
- RedirectController → ClickEventBuffer → ShortUrlRepository → [short_url]

## Architecture decision records

### ADR-MC-1 Enforce the limit from the persisted click_count, bypassing the redirect cache for limited links

- **Context:** Impact analysis found that (a) the redirect cache stores ShortUrl entities whose clickCount is stale, and (b) ClickEventBuffer persists counts asynchronously in batches (flush interval 1s).
- **Options:** [A: check the cached entity (fast, but never sees new clicks: limit never enforced), B: synchronous atomic UPDATE ... WHERE click_count < max_clicks on every redirect (exact, adds a write to the hot path), C: do not cache limited links; check the DB count, which is eventually consistent within one flush interval]
- **Decision:** C: limited links are read from the database on each redirect; unlimited links keep the cache path
- **Consequences:** Limit may be overshot by the clicks of one flush interval under burst load (documented). Unlimited links pay nothing. Option B remains the upgrade path if exactness is required.

## Risk register

| Id | Risk | L | I | Mitigation |
|---|---|---|---|---|
| R-MC-1 | Overshoot of the limit by up to one flush interval of clicks | MEDIUM | LOW | Documented; option B (atomic conditional update) if exactness becomes a requirement |
| R-MC-2 | Schema migration on existing data | LOW | MEDIUM | ALTER TABLE ... ADD COLUMN IF NOT EXISTS, nullable, no backfill |
| R-MC-3 | Public record constructors changed (UrlResponse/requests) | MEDIUM | MEDIUM | Impact analysis enumerates every call site; all updated in the same change set |
| R-X-2 | Code drift between analysis and implementation | LOW | MEDIUM | Anchored edits fail loudly; whitespace-tolerant fallback; full rollback |
