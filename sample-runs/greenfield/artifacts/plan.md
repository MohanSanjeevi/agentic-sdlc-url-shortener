# Implementation plan

| Task | Intent | Title | Depends on | Wave | AC |
|---|---|---|---|---|---|
| LH-T1 | LINK_HEALTH | Schema: link_health table | [] | 0 | [LH-AC3] |
| LH-T2 | LINK_HEALTH | Domain + repository + classifier | [LH-T1] | 1 | [LH-AC1] |
| LH-T3 | LINK_HEALTH | Prober / scheduler | [LH-T2] | 2 | [LH-AC3] |
| LH-T4 | LINK_HEALTH | REST API | [LH-T3] | 3 | [LH-AC2, LH-AC3, LH-AC4] |

**Parallel waves:** [[LH-T1], [LH-T2], [LH-T3], [LH-T4]]

**Test tasks:** [LH-T5] · **Doc tasks:** [LH-T6]

**Shared-file serialization:** []

```mermaid
flowchart LR
  LH_T1["LH-T1: Schema: link_health table"]
  LH_T2["LH-T2: Domain + repository + classifier"]
  LH_T1 --> LH_T2
  LH_T3["LH-T3: Prober / scheduler"]
  LH_T2 --> LH_T3
  LH_T4["LH-T4: REST API"]
  LH_T3 --> LH_T4
```
