# Design

**Risk level:** MEDIUM · **Parameters:** {}

## Components

- [SSRF_GUARD] util.UrlValidator (+isPrivateOrLocalHost)
- [TRUSTED_PROXY] util.ClientInfo (trusted-proxy aware resolution)
- [TRUSTED_PROXY] config.AppProperties (+trustedProxies)
- [TRUSTED_PROXY] web.RateLimitFilter / analytics.ClickEventBuffer (callers)
- [NEGATIVE_CACHE] service.UrlService (+missCache, invalidation on create)

## API / contract changes

- BEHAVIOUR: POST/PATCH reject private destinations with 400
- BEHAVIOUR: X-Forwarded-For ignored unless app.trusted-proxies lists the peer
- NEW METRIC cache.gets{cache=missCache}

## Schema changes


## Data flows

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

## Architecture decision records

### ADR-SG-1 Literal-address check without DNS resolution

- **Context:** Resolving at validation time adds latency and is still vulnerable to DNS rebinding.
- **Options:** [A: resolve DNS and check every A/AAAA record, B: literal check only]
- **Decision:** B for this iteration; A is required for any future server-side fetch feature
- **Consequences:** Hostnames that resolve to private IPs are not blocked (documented limitation).

### ADR-TP-1 Allow-list of proxy IPs instead of 'trust first hop'

- **Context:** Header-based client IP is only meaningful when set by infrastructure we control.
- **Options:** [A: keep trusting XFF (status quo, exploitable), B: never trust XFF (breaks behind LB), C: trust XFF only from configured proxy IPs, take right-most untrusted hop]
- **Decision:** C, with an empty default (secure by default)
- **Consequences:** Deployments behind a load balancer must set app.trusted-proxies, otherwise all clients share the LB IP bucket.

### ADR-NC-1 In-process negative cache with short TTL and invalidate-on-create

- **Context:** Misses are cheap to remember but must never hide a newly created link.
- **Options:** [A: no negative caching, B: Caffeine miss cache, 30s TTL, invalidated on create, C: Bloom filter of existing codes]
- **Decision:** B: simplest correct option for a single instance
- **Consequences:** Multi-instance: a miss cached on node B may hide a link created on node A for up to 30s (TTL bound). Move to a shared cache / pub-sub invalidation when scaling out.

## Risk register

| Id | Risk | L | I | Mitigation |
|---|---|---|---|---|
| R-SG-1 | Existing links to internal hosts keep working | LOW | LOW | Validation applies to new/updated links; a one-off report query can list existing ones |
| R-TP-1 | Behind an LB without config, all users share one rate-limit bucket | MEDIUM | MEDIUM | Release note + config documented; health of 429 rate monitored after deploy |
| R-NC-1 | Stale miss across instances for up to 30s after creation | MEDIUM | LOW | TTL bounded; documented; shared-cache invalidation when scaling out |
| R-X-2 | Code drift between analysis and implementation | LOW | MEDIUM | Anchored edits fail loudly; whitespace-tolerant fallback; full rollback |
