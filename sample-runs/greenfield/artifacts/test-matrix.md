# Test traceability matrix

| AC | Criterion | Tests |
|---|---|---|
| LH-AC1 | 2xx/3xx responses are HEALTHY; 401/403/405/429 count as reachable; other 4xx/5xx are BROKEN; network errors are UNREACHABLE | LinkHealthClassifierTest.java#classifiesHttpStatuses<br/>LinkHealthClassifierTest.java#networkErrorsAreUnreachable<br/>LinkHealthClassifierTest.java#privateAndLocalHostsAreNeverProbed |
| LH-AC2 | GET /api/v1/urls/{code}/health returns UNCHECKED for a link that was never probed | LinkHealthApiIntegrationTest.java#neverProbedLinkIsUnchecked |
| LH-AC3 | On-demand check records a result and returns it | LinkHealthApiIntegrationTest.java#onDemandCheckRecordsResult |
| LH-AC4 | GET /api/v1/link-health/report returns totals per status | LinkHealthApiIntegrationTest.java#reportReturnsTotals |
