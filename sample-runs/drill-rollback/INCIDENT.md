# Incident report: run drill-rollback-20261201-103022-132

**Status:** FAILED_ROLLED_BACK  
**Reason:** see timeline

## Timeline

| # | Time | Event | Stage | Detail |
|---|---|---|---|---|
| 60 | 2026-12-01T16:30:22.446751088Z | CHAOS_INJECTED | impl:MC-T3 | anchor-drift |
| 63 | 2026-12-01T16:30:22.456981026Z | ATTEMPT_FAILED | impl:MC-T3 | attempt 1 - ChangeConflictException: Anchor occurs 0 time(s) in src/main/java/com/example/urlshortener/service/UrlService.java |
| 64 | 2026-12-01T16:30:22.457398200Z | FALLBACK | impl:MC-T3 | Switching from implementation-agent to fallback implementation-agent-fuzzy-anchor |
| 65 | 2026-12-01T16:30:22.461312371Z | ATTEMPT_FAILED | impl:MC-T3 | attempt 1 - PermanentAgentException: Cannot relocate anchor in src/main/java/com/example/urlshortener/service/UrlService.java (0 whitespace-insensitive matches): the code changed semantically, a human must rebase the change |
| 66 | 2026-12-01T16:30:22.461641179Z | STAGE_FAILED | impl:MC-T3 | PermanentAgentException: Cannot relocate anchor in src/main/java/com/example/urlshortener/service/UrlService.java (0 whitespace-insensitive matches): the code changed semantically, a human must rebase the change |
| 67 | 2026-12-01T16:30:22.504993707Z | ROLLBACK | - | Restored 8 file(s) to baseline. Reason: Stage impl:MC-T3 failed: PermanentAgentException: Cannot relocate anchor in src/main/java/com/example/urlshortener/service/UrlService.java (0 whitespace-insensitive matches): the code changed semantically, a human must rebase the change |
| 69 | 2026-12-01T16:30:22.508374587Z | RUN_FINISHED | - | status=FAILED_ROLLED_BACK |

## State after the incident

- Workspace rolled back to baseline: yes (no differences from the original repository)
- Attempted changes preserved as evidence: `attempted-changes.diff`
- Original repository untouched (agents only write to the sandbox)
- Audit trail: `audit.jsonl` (verify with `verify-audit`)

## Recommended next action

Rebase the affected task on the current code (the target changed after analysis), then start a new run. Impact analysis will re-check feasibility before any edit.
