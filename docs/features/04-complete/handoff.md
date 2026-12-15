# Handoff: 04-complete (complete step attempt and retries)

## Built
- Endpoint: `POST /runs/{runId}/steps/{stepId}/completions` with `{workerId, attemptNumber, result}` → 200 `{runId, stepId, stepStatus, attemptCount, runStatus}` (D-023). Errors: 404 `RUN_NOT_FOUND`, `STEP_NOT_FOUND`; 400 `WORKER_ID_REQUIRED`, `ID_TOO_LONG`, `INVALID_ATTEMPT_NUMBER`, `INVALID_RESULT`, `MALFORMED_REQUEST`; 409 `STEP_NOT_IN_PROGRESS`, `WORKER_MISMATCH`, `ATTEMPT_MISMATCH`. The URL's ids win over the body (D-038).
- `domain/Run.complete(stepId, workerId, attemptNumber, result)`: every check first (D-017 order), then T2 (dependents' `unmetDependencies` go down, joining the ready set at 0), T3 (back to `pending` and into the ready set at once, D-010) or T4 (`failed`). `version++` once (D-060). Static `Run.checkAttemptNumber(Integer)`. Reverse dependency map `dependentsByStepId` built in the constructor.
- `domain/StepState`: `succeed()`, `retry()`, `fail()`, `dependencySucceeded()`, `hasAttemptsLeft()`, each with a status guard (`IllegalStateException`).
- `domain/CompletionResult` (`parse`: exactly `success` / `fail`), `domain/CompletionOutcome`, new `ErrorCode`s.
- `application/RunService.complete(...)`: run exists, then input checks before the lock, then `changeRun`. `changeRun` now takes a log-lines function and writes the lines **under the lock**, after the save (D-061), for claims too.
- `api/`: `CompleteRequest`, `CompletionResponse`, `RunController.complete`, new rows in `GlobalErrorHandler`.

## Tests added
447 tests in total, all green (107 new):
- `RunCompleteTest`: T-60 to T-63, T-64 to T-66 (U), T-68, T-69, T-70 (U), T-74, T-75, D-060 version
- `CompleteApiTest`: T-64 to T-66 (A), T-67 to T-71, T-73 · `CompletionResultTest`: T-67
- `RunServiceCompleteTest` (T-70 service order, D-051 save once) · `RunServiceLogTest`: T-76 (lines under the lock, in order, none on a rejection)
- `ConcurrentCompleteTest`: T-72 (20 repetitions, green 3 runs in a row) · `StepStateTest`: guards
- Shared helper `RecordingRunRepository` (moved out of `RunServiceClaimTest`)

## Deviations from plan
- None in design or scope. Phase 1 (D-061) changed spec, design and tradeoffs during implement, as the plan said; the human approved that.

## Decisions made or changed
- New and active: D-061 (transition log lines written under the run lock). Resolves deferred issue #11. Superseded: none.

## Next slice must know
- **T5 goes in one place.** `Run.complete`, the `else` branch after `state.fail()` (marked with a comment). Walk `dependentsByStepId` transitively, set each `pending` dependent to `blocked`, and remove it from the ready set (D-054). Add a `StepState.block()` with a guard.
- **Trap: `dependencySucceeded()` requires `PENDING`.** Once T5 exists, a diamond `d ← b, c` where `c` fails for good (so `d` is `blocked`) and then `b` succeeds will call `dependencySucceeded()` on a blocked `d`: `IllegalStateException` after `b` is already `succeeded`, so a half-applied change and a 500. Widen the guard to `BLOCKED` (still lower the count, never add a blocked step to the ready set), or skip blocked dependents. Required test: extend T-82 to let `c` succeed late. See issue below.
- **Run status.** `Run.status()` still returns `RUNNING`; every completion response says `running`. Slice 05 derives it (R-7). The response already reads `status()` after the change, so only `status()` needs work.
- **I-5 and I-8** are not in `ReadinessOracle.assertInvariants` yet. Add them with T5 so every existing domain test checks them.
- **T-62 pins today's gap**: after a final failure the dependent stays `pending` with `unmetDependencies` unchanged. Slice 05 must change that assertion to `blocked`.
- **Logging.** Pass the lines as the third argument to `changeRun`; for T5, one `step_transition` line per blocked step (`pending → blocked`), in the same change. Never log outside `changeRun`.
- **Checks.** Input checks before the lock (D-059, D-017); every domain check before the first change (all or nothing, state-machine §5).
- **Java.** `./mvnw test` needs `JAVA_HOME=/opt/homebrew/opt/openjdk@21` on this Mac.

## Open issues
- Slice 05: the `dependencySucceeded()` guard rejects a `blocked` dependent, so a late success in a diamond after a final failure will half-apply and return 500 once T5 exists. Widen the guard (and lower the count for blocked steps, I-11) and add the diamond test with one final failure and one late success (review S-2).
