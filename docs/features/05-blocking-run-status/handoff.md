# Handoff: 05-blocking-run-status (blocking propagation and run status)

Written at close. The next slice reads this instead of earlier research and plans.

## Built
- `domain/Run.complete(...)`, T4 branch: T5 cascade. A private read-only walk `dependentsToBlock(failedStepId)` goes breadth first over `dependentsByStepId`, skips steps already `blocked`, asserts no dependent is in the ready set (D-054), checks each step's guard, and only then `state.fail()` and `block()` on every collected step. Same call, one `version++` (D-060).
- `domain/Run.complete(...)`, T2 branch: checks every dependent's guard before `state.succeed()`; adds a dependent to the ready set only if it is `pending` at count 0. Fixes issue #13 (late success into a blocked diamond step).
- `domain/Run.status()`: derived on every read by one pass over the steps (R-7, state-machine §3, D-004): any `pending`/`in_progress` → `running`; else all `succeeded` → `succeeded`; else `failed`. No field behind it.
- `domain/StepState`: `block()` (T5, `pending` only), `checkCanBlock()`, `checkCanCountDependencySucceeded()`; `dependencySucceeded()` now accepts `pending` or `blocked` (I-11 holds for blocked steps).
- `domain/CompletionOutcome`: new `List<String> blockedStepIds` (walk order, unmodifiable). Domain data for logging only; `CompletionResponse` ignores it, so no response body changed.
- `application/RunService.complete`: logs the step's own line, then one `pending → blocked` line per blocked step, all inside `changeRun` under the lock (D-061, D-062: `workerId=` empty, `attemptNumber=0`).
- No new endpoints. Summaries, start responses and completion responses now report `succeeded` / `failed`.

## Tests added
481 tests in total, all green (34 new since slice 04); concurrency tests green 3 runs in a row.
- `RunBlockingTest`: T-80 to T-83, T-85 (U), T-88, T-90 · `RunStatusTest`: T-84 to T-86 (U)
- `RunCompleteAtomicityTest`: state-machine §5 all-or-nothing for T2 and T4+T5 with a broken guard (review S-1)
- `RunApiTest`: T-84 (A), T-85 (A), T-89 · `ClaimApiTest`: T-87 · `RunServiceLogTest`: T-81, T-88 log lines
- `StepStateTest`: `block`, widened `dependencySucceeded` guards · `ReadinessOracle` now checks I-5 and I-8
- Changed: T-62 (dependent now `blocked`), T-63 (run now `failed`)

## Deviations from plan
- None. Review S-1 fix (check every guard before the first change) went beyond the plan but keeps the existing state-machine §5 promise; no decision change.

## Decisions made or changed
- New and active: D-062 (a `pending → blocked` log line carries the blocked step's own empty worker and attempt 0). Superseded: none.

## Next slice must know
- **Readiness is complete now.** A run's ready set changes on claim (T1), retry (T3), success (T2) and never contains a blocked step (T5). `Run.hasRunnableSteps()` is the one question slice 05b's `runsWithRunnableSteps()` / `tryClaim` should ask; a finished run always answers `false` (T-87, T-90), so dispatch needs no "finished run" special case.
- **All or nothing means guards first.** Every domain method checks the guards of *every* step it will touch before the first mutation, including "impossible" assertions. Slice 04 S-2 and slice 05 S-1 were both an assertion throwing after a step had already changed. `InMemoryRunRepository` stores runs by reference, so a half-applied change is visible at once. Use `Run.stepState(id)` (package-private) to force states the public API rules out, as `RunCompleteAtomicityTest` does.
- **`Run.status()` is O(V) per read.** Fine at NFR-9 sizes. Don't cache it in `Run`; if 05b's dispatch needs "is this run finished?" use `hasRunnableSteps()` instead, which is O(1).
- **Reuse `CompletionOutcome.blockedStepIds`** for slice 06 metrics (`scheduler.steps.blocked`, NFR-16) rather than re-diffing state.
- **Logging.** Every line still goes through `changeRun`'s log-lines function under the lock. `TransitionLog` now writes a `null` worker as empty `workerId=`.
- **Test helpers.** `ReadinessOracle.assertInvariants` checks I-1 to I-8, I-10, I-11; call it after every operation in new domain tests. `ReadinessOracle.runStatusOf` is an independent status rule for I-8.
- **Java.** `./mvnw test` needs `JAVA_HOME=/opt/homebrew/opt/openjdk@21` on this Mac.

## Open issues
- None. Issue #13 (slice 04 S-2) is fixed here and closed with this slice. Unfixed review nits are listed on the pull request.
