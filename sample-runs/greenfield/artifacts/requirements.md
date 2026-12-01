# Requirements: Link health monitoring (new bounded context)

**Original request:** Build a new link health monitoring capability: periodically probe each short link's destination, store the latest result, and expose health per link plus a fleet-wide report so operations can find dead links.

**Normalized problem:** Deliver: Link health monitoring for short-link destinations.

## Ambiguity (score 0.0)

No vague terms detected.


## Functional requirements

- FR-1 [LINK_HEALTH] Scheduled background job probes active short links' destinations (HTTP HEAD)
- FR-2 [LINK_HEALTH] Persist the latest probe result per link (status, HTTP code, latency, error, consecutive failures)
- FR-3 [LINK_HEALTH] GET /api/v1/urls/{code}/health returns the link's latest health (UNCHECKED when never probed)
- FR-4 [LINK_HEALTH] POST /api/v1/urls/{code}/health/check triggers an on-demand probe
- FR-5 [LINK_HEALTH] GET /api/v1/link-health/report returns counts per status and the list of broken links

## Non-functional requirements

- Probing must never block or slow the redirect path
- Each probe has a hard timeout (default 5s) and bounded concurrency (4)
- Feature can be disabled via app.link-health.enabled=false

## Acceptance criteria

- **LH-AC1** 2xx/3xx responses are HEALTHY; 401/403/405/429 count as reachable; other 4xx/5xx are BROKEN; network errors are UNREACHABLE
- **LH-AC2** GET /api/v1/urls/{code}/health returns UNCHECKED for a link that was never probed
- **LH-AC3** On-demand check records a result and returns it
- **LH-AC4** GET /api/v1/link-health/report returns totals per status

## Assumptions

- Probing every 15 minutes is fresh enough for dashboards
- HEAD is supported by most destinations

## Out of scope

- Alerting / notifications on broken links
- Historical health time series
