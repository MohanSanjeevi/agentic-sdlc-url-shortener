# Reliability report

| Metric | Value |
|---|---|
| Runs | 5 |
| Run success rate (failure drills fail by design) | 0.6 |
| Stage executions | 67 |
| Retry frequency (retries / stage execution) | 0.015 |
| Fallback activations | 1 |
| Remediation cycles | 1 |
| Re-plans (lineage invalidations + review loops) | 4 |
| Rollback frequency (rollbacks / run) | 0.4 |
| MTTR (failure detected -> recovered) | 156 ms |
| Agent latency p50 / p95 (excl. human wait) | 724 / 1083 ms |

| Run | Type | Status | Retries | Fallbacks | Remediations | Rollbacks | MTTR ms | Agent latency ms |
|---|---|---|---|---|---|---|---|---|
| greenfield-20261201-103018-777 | GREENFIELD | COMPLETED | 0 | 0 | 0 | 0 | - | 724 |
| brownfield-20261201-103019-716 | BROWNFIELD | COMPLETED | 1 | 0 | 1 | 0 | 156 | 1083 |
| ambiguous-20261201-103020-985 | AMBIGUOUS | COMPLETED | 0 | 0 | 0 | 0 | - | 951 |
| drill-rollback-20261201-103022-132 | BROWNFIELD | FAILED_ROLLED_BACK | 0 | 1 | 0 | 1 | - | 332 |
| drill-safestop-20261201-103022-635 | BROWNFIELD | SAFE_STOPPED | 0 | 0 | 0 | 1 | - | 299 |
