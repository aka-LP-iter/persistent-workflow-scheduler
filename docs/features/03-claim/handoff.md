# Handoff: 03-claim (claim runnable steps within one run)

## Built
- Endpoint: `POST /runs/{runId}/claims` with `{workerId, maxCount}` → 200 with `[{stepId, attemptNumber}]` in claim order, possibly `[]`. Errors: 404 `RUN_NOT_FOUND`, 400 `WORKER_ID_REQUIRED`, `ID_TOO_LONG`, `INVALID_MAX_COUNT`, `MALFORMED_REQUEST`. A `runId` in the body is ignored (D-038, T-51).
- `domain/Run`: the ready set (`TreeSet` in `ClaimOrder`), `claim(workerId, maxCount)`, `hasRunnableSteps()`, `version()`, static `checkMaxCount(Integer)`. Package-private test hooks `readyStepIds()` and `unmetDependencies(stepId)`.
- `domain/StepState`: `unmetDependencies`, and `claim(workerId)` (T1), which throws `IllegalStateException` if not `PENDING`.
- `domain/ClaimOrder` (priority desc, then stepId asc: the one home of the rule), `domain/ClaimedStep(stepId, attemptNumber)`, `IdRules.checkWorkerId`, `ErrorCode.WORKER_ID_REQUIRED` and `INVALID_MAX_COUNT`.
- `domain/RunRepository`: `findLock(runId)` and `save(run)`. `InMemoryRunRepository` keeps run and lock together in one entry (D-057). `RunLocks` is gone.
- `application/RunService`: `claim(runId, workerId, maxCount)` and the private `changeRun(runId, change)`, the only path that saves (D-051).
- `application/TransitionLog` (package-private): builds the `step_transition` line (NFR-14) and escapes control characters (D-045).
- `api/`: `ClaimRequest`, `ClaimedStepResponse`, `RunController.claim`.

## Tests added
All green, 340 tests in total (97 new):
- `RunClaimTest`: T-40 to T-45, T-50, T-52, T-53, D-060 version
- `ClaimOrderTest`: T-41, T-50 · `ClaimApiTest`: T-46, T-47, T-48 (A), T-51
- `InMemoryRunRepositoryTest`, `RunServiceClaimTest`: T-48 (U), D-051 save once, D-059 order
- `ConcurrentClaimTest`: T-49 (50 threads, 200 steps, 20 rounds, green 3 times) · `ArchitectureTest`: T-54
- Supporting: `StepStateTest`, `IdRulesTest`, `TransitionLogTest`; helpers `ReadinessOracle`, `TestWorkflows`

## Deviations from plan
- None in design or scope. Some extra supporting cases. The review's should-fix (the `TransitionLog` comment claimed more than the escaping does) is fixed by correcting the comment and test name, so D-045 is unchanged.

## Decisions made or changed
- New and active: D-059 (claim checks the run before its input), D-060 (version goes up once per change, inside the run).
- Superseded: none. D-057 (lock stored with the run) was decided before the slice and built here.

## Next slice must know
- **Changing a run.** Add `RunService.complete` the same way as `claim`: the cheap checks that D-017 puts before the lock, then `changeRun(runId, run -> run.complete(...))`. Never call `withRunLock` for a change; it does not save, and no in-memory test would notice.
- **`version`.** `Run.complete` must do `version++` once, and only if it changed something (D-060). Add a test like `RunClaimTest`'s two version tests.
- **Ready set.** It holds `StepDefinition`s, sorted by `ClaimOrder`. T2 must lower each dependent's `unmetDependencies` and add it at 0; T3 must put the step back. Add the reverse dependency map in the `Run` constructor (design §2). Run `ReadinessOracle.assertInvariants` after every step of the new tests: it compares the set to a full scan.
- **`StepState` setters.** Add the T2/T3/T4 changes as methods on `StepState` with a guard like `claim`, so `Run` never sets fields directly.
- **All or nothing.** `Run.claim` checks its input before changing anything. Do the same in `complete`: every check before the first change.
- **Log lines** are built by `TransitionLog.stepTransition` and logged with `log.info("{}", line)` after the lock is released. Reuse it for T2 to T4. Order across threads is not guaranteed (open issue below).
- **Run lookup.** `repository.findLock(runId).isEmpty()` is the cheap "run exists" check before the lock. Runs are never removed, so it cannot disagree with the later lookup.
- **Test helpers.** `TestWorkflows.step(...)` / `workflow(...)` build valid definitions through the validator. API tests read the `runId` from the start response; only `RunIdSequenceTest` expects exact ids.
- **Java.** `./mvnw test` needs `JAVA_HOME=/opt/homebrew/opt/openjdk@21` on this Mac.

## Open issues
- Slice 04: step transition log lines are written after the lock is released, so a failed completion (T3) and an immediate re-claim by another thread can log in reverse order. Decide whether to log under the lock or document the order in design §7 (review nit 1).
