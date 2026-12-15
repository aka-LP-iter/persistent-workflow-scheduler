# Progress: 03-claim (claim runnable steps within one run)

Updated by the implement session after every step, so a new session can resume.

## Phase 1: Decision entries D-059 and D-060
- [x] D-059 and D-060 added to `decisions.md`
- [x] Affected docs updated: spec §2.3, test-plan T-47 and T-48, slices.md 03, design §2 and §8.1, tradeoffs.md
- [x] `./mvnw test` green (243, unchanged)
- [ ] Committed: `<hash>`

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
- [ ] Committed: `<hash>`

## Phase 5: `POST /runs/{runId}/claims`
- [ ] Tests written: T-46, T-47, T-48 (A), T-51, success and `[]` responses
- [ ] Code written: `ClaimRequest`, `ClaimedStepResponse`, `RunController.claim`
- [ ] `./mvnw test` green
- [ ] Manual `curl` check
- [ ] Committed: `<hash>`

## Notes for a resuming session
- Plan approved by the human on 2026-12-15, including D-059 and D-060. Start with Phase 1.

## Deviations from plan
- None.
