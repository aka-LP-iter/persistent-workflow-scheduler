# Progress: 03-claim (claim runnable steps within one run)

Updated by the implement session after every step, so a new session can resume.

## Phase 1: Decision entries D-059 and D-060
- [x] D-059 and D-060 added to `decisions.md`
- [x] Affected docs updated: spec §2.3, test-plan T-47 and T-48, slices.md 03, design §2 and §8.1, tradeoffs.md
- [x] `./mvnw test` green (243, unchanged)
- [x] Committed: `1d79c88`

## Phase 2: The lock lives with the run, and the ownership rule
- [x] Tests written: T-48 (U, `InMemoryRunRepositoryTest`), T-54 (`ArchitectureTest`)
- [x] Code written: `findLock`, `save`, `RunEntry`, `RunLocks` removed, two tests moved to `findLock`
- [x] `./mvnw test` green (252)
- [x] T-35 run 3 times
- [x] Committed: `8910d2b`

## Phase 3: Readiness and `Run.claim` in the domain
- [x] Tests written: T-40, T-41, T-42, T-43, T-44, T-45, T-50, T-52, T-53, version (D-060), no change on rejected input, `checkWorkerId`, `StepState.claim` guard; `ReadinessOracle`
- [x] Code written: `ClaimOrder`, `ClaimedStep`, `StepState`, `Run`, `IdRules.checkWorkerId`, `ErrorCode` + `GlobalErrorHandler` rows
- [x] `./mvnw test` green (292)
- [x] Committed: `7a67817`

## Phase 4: `RunService.claim`, save, log line, concurrency
- [x] Tests written: T-48 (U, service), D-059 order, D-051 save once, T-49, `TransitionLogTest`
- [x] Code written: `changeRun`, `RunService.claim`, `TransitionLog`
- [x] `./mvnw test` green (324)
- [x] `ConcurrentClaimTest` green 3 times (20 rounds each)
- [x] Committed: `3ed4e8f`

## Phase 5: `POST /runs/{runId}/claims`
- [x] Tests written: T-46, T-47, T-48 (A), T-51, success and `[]` responses
- [x] Code written: `ClaimRequest`, `ClaimedStepResponse`, `RunController.claim`
- [x] `./mvnw test` green (340)
- [x] Manual `curl` check (2026-12-15, port 18080): register 201; start → `run-1`; claim with `runId` in the body and `maxCount` 1 → `[{"stepId":"validate","attemptNumber":1}]`; claim `maxCount` 5 → `[{"stepId":"load-model","attemptNumber":1}]`; again → `[]`; `maxCount` 0 → 400 `INVALID_MAX_COUNT`; unknown run with blank `workerId` and `maxCount` 0 → 404 `RUN_NOT_FOUND`; summary shows both steps `in_progress` with their workers; two `event=step_transition … from=pending to=in_progress` log lines
- [x] Committed: this commit (`slice-03: claim endpoint`)

## Notes for a resuming session
- Plan approved by the human on 2026-12-15, including D-059 and D-060.
- All five phases done (2026-12-15). Next: `/review-slice 03-claim`.

## Deviations from plan
- None in design or scope. Small additions beyond the listed tests: extra supporting cases (`ClaimOrder` with extreme priorities, `save` of a different `Run` object with a held id, escaping of `runId`/`stepId` and backslashes, JSON `null` `maxCount`, missing `workerId`).
- `RunService` logs the line as `log.info("{}", line)` so a client value can never act as an SLF4J format string.
- Process note: the first Phase 1 commit accidentally included the untracked `docs/agent-commands/test-slice.md`; the two local, unpushed commits were rewritten without it before going on (file left untracked).
