# Implementation plan

| Task | Intent | Title | Depends on | Wave | AC |
|---|---|---|---|---|---|
| SG-T1 | SSRF_GUARD | Validator: private host guard | [] | 0 | [SG-AC1, SG-AC2, SG-AC3] |
| TP-T1 | TRUSTED_PROXY | Config: trusted proxies | [] | 0 | [TP-AC2] |
| TP-T2 | TRUSTED_PROXY | Resolver: trusted-proxy aware clientIp | [] | 0 | [TP-AC1, TP-AC2] |
| TP-T3 | TRUSTED_PROXY | Callers: rate limiter + analytics | [TP-T1, TP-T2] | 1 | [TP-AC3] |
| NC-T1 | NEGATIVE_CACHE | Service: miss cache | [] | 0 | [NC-AC1, NC-AC2] |

**Parallel waves:** [[SG-T1, TP-T1, TP-T2, NC-T1], [TP-T3]]

**Test tasks:** [SG-T2, TP-T4, NC-T2] · **Doc tasks:** [SG-T3, TP-T5, NC-T3]

**Shared-file serialization:** []

```mermaid
flowchart LR
  SG_T1["SG-T1: Validator: private host guard"]
  TP_T1["TP-T1: Config: trusted proxies"]
  TP_T2["TP-T2: Resolver: trusted-proxy aware clientIp"]
  TP_T3["TP-T3: Callers: rate limiter + analytics"]
  TP_T1 --> TP_T3
  TP_T2 --> TP_T3
  NC_T1["NC-T1: Service: miss cache"]
```
