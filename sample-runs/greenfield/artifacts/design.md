# Design

**Risk level:** HIGH · **Parameters:** {ssrfGuard=true}

## Components

- [LINK_HEALTH] linkhealth.LinkHealth (entity, table link_health)
- [LINK_HEALTH] linkhealth.LinkHealthRepository
- [LINK_HEALTH] linkhealth.LinkHealthClassifier (pure function, unit-testable)
- [LINK_HEALTH] linkhealth.LinkHealthChecker (scheduler + WebClient prober)
- [LINK_HEALTH] linkhealth.LinkHealthController (REST)

## API / contract changes

- NEW GET /api/v1/urls/{code}/health
- NEW POST /api/v1/urls/{code}/health/check
- NEW GET /api/v1/link-health/report

## Schema changes

- LINK_HEALTH: additive schema change (see tasks)

## Data flows

- RedirectController → ClickEventBuffer → ShortUrlRepository → [short_url]
- UrlController → UrlService → ShortUrlRepository → [short_url]
- RedirectController → UrlService → ClickEventRepository → [click_event]
- RedirectController → UrlService → ShortUrlRepository → [short_url]
- UrlController → UrlService → ClickEventRepository → [click_event]

## Architecture decision records

### ADR-LH-1 Separate table instead of columns on short_url

- **Context:** Health data changes on a different cadence than link metadata and is written by a background job.
- **Options:** [A: add columns to short_url, B: new link_health table keyed by code]
- **Decision:** B: new link_health table (one row per code, upserted)
- **Consequences:** No write contention with redirects/click counters; additive migration; orphan rows possible after a link is deleted (acceptable, tiny).

### ADR-LH-2 Probe with HEAD via the reactive WebClient, no redirect following

- **Context:** Probing must be cheap for targets and non-blocking for us.
- **Options:** [A: GET full body, B: HEAD, treat 405 as reachable]
- **Decision:** B: HEAD with 5s timeout, concurrency 4, redirects not followed
- **Consequences:** Some servers mishandle HEAD; 405 is treated as reachable to avoid false BROKEN results.

### ADR-REVIEW-1 Design review constraint

- **Context:** Design review rejected the previous version: Reviewer feedback: Probing user-supplied URLs server-side is an SSRF vector. Never probe private, loopback or cloud metadata addresses.
- **Options:** [Keep previous design, Apply reviewer constraint]
- **Decision:** Apply reviewer constraint: enable SSRF guard: never probe private/loopback/link-local destinations
- **Consequences:** Design version superseded; downstream stages consume the new version only

## Risk register

| Id | Risk | L | I | Mitigation |
|---|---|---|---|---|
| R-LH-2 | Probing hammers third-party sites | LOW | MEDIUM | 15-minute interval, HEAD only, bounded concurrency |
| R-LH-3 | Schema change on shared database | LOW | MEDIUM | Additive CREATE TABLE IF NOT EXISTS; no existing table altered |
| R-X-2 | Code drift between analysis and implementation | LOW | MEDIUM | Anchored edits fail loudly; whitespace-tolerant fallback; full rollback |
| R-LH-1 | SSRF via server-side probing | LOW | HIGH | MITIGATED: private/local addresses skipped, redirects not followed |
