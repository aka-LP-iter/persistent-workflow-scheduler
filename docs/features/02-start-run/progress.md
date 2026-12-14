# Progress: 02-start-run (start run and run summary)

Updated by the implement session after every step, so a new session can resume.

## Before phase 1
- [x] Plan, D-051 and D-052 approved by the human on 2026-12-14
- [x] D-051, D-052 and the docs they affect committed (commit `slice-02: plan approved, D-051 ...`)

## Phase 1: Run aggregate and the requestId rule
- [x] Tests written: T-36 (unit), `IdRulesTest` (supporting T-33)
- [x] Code written
- [x] `./mvnw test` green
- [x] Committed: the commit `slice-02: phase 1 Run aggregate and the requestId rule`

## Phase 2: Storage, locks and idempotent start
- [x] Tests written: T-35, and 20 different pairs at once (supporting)
- [x] Code written
- [x] T-35 checked against a `get` followed by a `put` (not committed)
- [x] `ConcurrentStartRunTest` green 3 times in a row
- [x] `./mvnw test` green
- [x] Committed: the commit `slice-02: phase 2 storage, locks and idempotent start`

## Phase 3: POST /workflows/{workflowName}/runs
- [ ] Tests written: T-30, T-31, T-32, T-33, T-34, T-38, `StatusNamesTest` (supporting)
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 4: GET /runs/{runId}
- [ ] Tests written: T-36 (API), T-37
- [ ] Code written
- [ ] Start and summary checked with `curl` against the running service
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Notes for a resuming session
- Phases 1 and 2 are done (218 tests, of which 100 are repetitions in `ConcurrentStartRunTest`). Next: phase 3. With `get` then `put`, 48 of those 100 failed.

## Deviations from plan
- None.
