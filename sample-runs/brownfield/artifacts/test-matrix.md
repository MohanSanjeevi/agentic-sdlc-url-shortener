# Test traceability matrix

| AC | Criterion | Tests |
|---|---|---|
| MC-AC1 | A link created with maxClicks=1 redirects once and then returns 410 | MaxClicksIntegrationTest.java#linkStopsRedirectingAfterMaxClicks |
| MC-AC2 | maxClicks is returned in the create/get response | MaxClicksIntegrationTest.java#linkStopsRedirectingAfterMaxClicks |
| MC-AC3 | maxClicks <= 0 is rejected with 400 | MaxClicksIntegrationTest.java#rejectsNonPositiveMaxClicks |
| MC-AC4 | Raising maxClicks via PATCH re-enables an exhausted link | MaxClicksIntegrationTest.java#raisingTheLimitReEnablesTheLink |
