# Release readiness

**Proposed version bump:** MINOR

## Checklist

- [x] Validation gate passed
- [x] Every acceptance criterion traced to a test
- [x] Design reviewed (ADRs recorded)
- [x] Protected changes approved (1 approval decision(s))
- [x] No destructive SQL in the change set (additive migration only)
- [x] Rollback plan documented
- [x] Audit trail hash chain intact

## Rollback plan

1. Revert the release commit (`git revert`) or `git apply -R release/changes.patch`.
2. No schema change.
3. Feature flags/config: see change note; disable via configuration where available.
4. Watch after deploy: 5xx rate, 429 rate, redirect p99, `shortener.clicks.dropped`.

## Patch

`release/changes.patch` (14 files)
