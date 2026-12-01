# Requirements: Per-link click limit (maxClicks) on the existing service

**Original request:** Add an optional per-link click limit (maxClicks) to the existing URL shortener: once a link has been followed maxClicks times it must stop redirecting. The limit must be settable at creation and raisable via PATCH.

**Normalized problem:** Deliver: Per-link maximum click limit.

## Ambiguity (score 0.0)

No vague terms detected.


## Functional requirements

- FR-1 [MAX_CLICKS] POST /api/v1/urls accepts optional positive maxClicks
- FR-2 [MAX_CLICKS] PATCH /api/v1/urls/{code} can set/raise maxClicks
- FR-3 [MAX_CLICKS] Responses expose maxClicks
- FR-4 [MAX_CLICKS] Redirect returns 410 Gone once clickCount >= maxClicks

## Non-functional requirements

- No extra database round-trip for links without a limit (cache path unchanged)
- Backward compatible: existing clients and rows unaffected (column nullable)

## Acceptance criteria

- **MC-AC1** A link created with maxClicks=1 redirects once and then returns 410
- **MC-AC2** maxClicks is returned in the create/get response
- **MC-AC3** maxClicks <= 0 is rejected with 400
- **MC-AC4** Raising maxClicks via PATCH re-enables an exhausted link

## Assumptions

- Eventual consistency of the limit (one flush interval) is acceptable for marketing links

## Out of scope

- Per-visitor limits
- Exact (transactional) enforcement
