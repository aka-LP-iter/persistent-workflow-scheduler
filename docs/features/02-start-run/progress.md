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
- [x] Tests written: T-30, T-31, T-32, T-33, T-34, T-38, `StatusNamesTest` (supporting)
- [x] Code written
- [x] `./mvnw test` green
- [x] Committed: the commit `slice-02: phase 3 start run endpoint`

## Phase 4: GET /runs/{runId}
- [x] Tests written: T-36 (API), T-37
- [x] Code written
- [x] Start and summary checked with `curl` against the running service
- [x] `./mvnw test` green
- [x] Committed: the commit `slice-02: phase 4 run summary endpoint`

## After review: fix findings 1 and 2 of review.md
- [x] Finding 1: T-32 also covers a `requestId` in another case. The T-32 row in the test plan lists it.
- [x] Finding 2: `RunServiceLockTest` checks that the summary and a repeated start wait for the run lock
- [x] Each new test shown to fail on the bug it guards against (not committed)
- [x] `./mvnw test` green (241 tests)
- [x] Committed: the commit `slice-02: fix review findings 1 and 2`
- [x] Nits 3 to 5 fixed: the commit `slice-02: fix review nits` (message text, test structure and a comment; 243 tests)

## Notes for a resuming session
- All four phases, the review and its fixes are done. Next: `/close-slice 02-start-run`.

## Deviations from plan
- None.
