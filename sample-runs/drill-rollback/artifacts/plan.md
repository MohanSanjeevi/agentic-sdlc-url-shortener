# Implementation plan

| Task | Intent | Title | Depends on | Wave | AC |
|---|---|---|---|---|---|
| MC-T1 | MAX_CLICKS | Schema + entity: max_clicks | [] | 0 | [MC-AC1] |
| MC-T2 | MAX_CLICKS | API contract: DTO fields | [] | 0 | [MC-AC2, MC-AC3] |
| MC-T3 | MAX_CLICKS | Service: persist, update, enforce, expose | [MC-T1, MC-T2] | 1 | [MC-AC1, MC-AC2, MC-AC4] |

**Parallel waves:** [[MC-T1, MC-T2], [MC-T3]]

**Test tasks:** [MC-T4] · **Doc tasks:** [MC-T5]

**Shared-file serialization:** []

```mermaid
flowchart LR
  MC_T1["MC-T1: Schema + entity: max_clicks"]
  MC_T2["MC-T2: API contract: DTO fields"]
  MC_T3["MC-T3: Service: persist, update, enforce, expose"]
  MC_T1 --> MC_T3
  MC_T2 --> MC_T3
```
