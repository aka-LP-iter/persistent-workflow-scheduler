# Progress: 02-start-run (start run and run summary)

Updated by the implement session after every step, so a new session can resume.

## Before phase 1
- [ ] Plan approved by the human, with an answer on D-051, D-052 and the "To confirm" items
- [ ] Approved decisions and the docs they affect committed: `<hash>`

## Phase 1: Run aggregate and the requestId rule
- [ ] Tests written: T-36 (unit), `IdRulesTest` (supporting T-33)
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 2: Storage, locks and idempotent start
- [ ] Tests written: T-35, and 20 different pairs at once (supporting)
- [ ] Code written
- [ ] T-35 checked against a `get` followed by a `put` (not committed)
- [ ] `ConcurrentStartRunTest` green 3 times in a row
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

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
- Nothing started yet.

## Deviations from plan
- None.
