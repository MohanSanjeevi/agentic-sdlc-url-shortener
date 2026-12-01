# Test traceability matrix

| AC | Criterion | Tests |
|---|---|---|
| SG-AC1 | Private, loopback, link-local and metadata hosts are classified as private | UrlValidatorSsrfTest.java#privateHostsAreDetected |
| SG-AC2 | Public hosts and IPs are allowed | UrlValidatorSsrfTest.java#publicHostsAreAllowed |
| SG-AC3 | POST /api/v1/urls with http://169.254.169.254/... returns 400 | UrlValidatorSsrfTest.java#apiRejectsMetadataAddress |
| TP-AC1 | A spoofed X-Forwarded-For from an untrusted peer is ignored | ClientIpResolutionTest.java#spoofedHeaderFromUntrustedPeerIsIgnored |
| TP-AC2 | Behind a trusted proxy, the right-most untrusted X-Forwarded-For hop is used | ClientIpResolutionTest.java#rightMostUntrustedHopIsUsedBehindTrustedProxy |
| TP-AC3 | Rotating X-Forwarded-For values no longer bypasses the write rate limit | RateLimitSpoofingIntegrationTest.java#rotatingForwardedForDoesNotBypassRateLimit |
| NC-AC1 | A code that 404'd and is then created redirects immediately (no stale miss) | NegativeCacheIntegrationTest.java#creatingALinkInvalidatesTheCachedMiss |
| NC-AC2 | Repeated requests for an unknown code are served from the miss cache (cache hit metric > 0) | NegativeCacheIntegrationTest.java#repeatedMissesAreServedFromCache |
