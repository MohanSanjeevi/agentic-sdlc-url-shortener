# Requirements: "Make it more secure and faster for enterprise"

**Original request:** Make the URL shortener more secure and faster so it is ready for enterprise customers.

**Amendment:** Security review addendum: also block shortening of private network and cloud metadata addresses (SSRF precondition).

**Normalized problem:** Deliver: Block shortening of private, loopback and cloud-metadata addresses; Fix: client IP spoofing via X-Forwarded-For (rate-limit bypass, analytics poisoning); Negative cache for unknown short codes.

## Ambiguity (score 1.0)

- **Q-SEC** 'More secure' against what? Pick the threats to address in this iteration. → `a`
- **Q-PERF** 'Faster' for which path and what target? (e.g. 'a; p99 < 50ms') → `a; p99 redirect latency < 50ms under scanner traffic`
- **Q-SCOPE** What does 'enterprise-ready' include for this release? → `c`

## Functional requirements

- FR-1 [SSRF_GUARD] Reject URLs whose host is a literal private, loopback, link-local or CGNAT address, or localhost/*.local/*.internal
- FR-2 [TRUSTED_PROXY] New config app.trusted-proxies (list of proxy IPs; default empty = never trust headers)
- FR-3 [TRUSTED_PROXY] Rate limiting and click analytics use the trusted-proxy aware resolver
- FR-4 [NEGATIVE_CACHE] Unknown codes are remembered for 30s and answered 404 without a DB query
- FR-5 [NEGATIVE_CACHE] Creating a link immediately invalidates a cached miss for its code

## Non-functional requirements

- Clarified target (Q-PERF): p99 redirect latency < 50ms under scanner traffic
- No DNS resolution at validation time (no latency, no DNS probing)
- Secure by default
- No behaviour change for deployments that configure their load balancer IPs
- Redirect p99 latency target < 50 ms under scanner traffic (to be confirmed by load test)
- Bounded memory (same max size as the redirect cache)

## Acceptance criteria

- **SG-AC1** Private, loopback, link-local and metadata hosts are classified as private
- **SG-AC2** Public hosts and IPs are allowed
- **SG-AC3** POST /api/v1/urls with http://169.254.169.254/... returns 400
- **TP-AC1** A spoofed X-Forwarded-For from an untrusted peer is ignored
- **TP-AC2** Behind a trusted proxy, the right-most untrusted X-Forwarded-For hop is used
- **TP-AC3** Rotating X-Forwarded-For values no longer bypasses the write rate limit
- **NC-AC1** A code that 404'd and is then created redirects immediately (no stale miss)
- **NC-AC2** Repeated requests for an unknown code are served from the miss cache (cache hit metric > 0)

## Assumptions

- No legitimate use case shortens internal addresses
- The deployment knows its load balancer IPs
- Single application instance (or tolerance of a 30s cross-instance window)

## Out of scope

- Enterprise features beyond the selected items (SSO, multi-tenancy): follow-up epic
- DNS-resolving validation
- Re-validation of existing links
- CIDR ranges in app.trusted-proxies (exact IPs only in this iteration)
- Distributed cache invalidation
