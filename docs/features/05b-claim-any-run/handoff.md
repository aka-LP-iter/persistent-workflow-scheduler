# Handoff: 05b-claim-any-run (claim from any run)

Written at close. The next slice reads this instead of earlier research and plans.

## Built
- `domain/RunRepository.runIds()`: every stored run id, a new unmodifiable list, weakly consistent (D-063). `InMemoryRunRepository` copies its key set.
- `application/RunService`: a private `LockMode` (`WAIT` = `lock()`, `SKIP` = `tryLock()`) on both `withRunLock` and `changeRun` (D-063). Start, summary, per-run claim and complete wait, as before.
  - `runsWithRunnableSteps()`: asks `Run.hasRunnableSteps()` of every run under `SKIP`; a busy run is left out.
  - `tryClaim(runId, workerId, maxCount)`: `Run.claim` under `SKIP`, same save and log lines as `claim`; a busy or unknown run gives `[]`, never `404`.
- `application/DispatchService.claim(workerId, maxCount)`: checks `workerId` then `maxCount` (spec §2.3 without the run check), lists ready runs once, sorts them by `lastServed` then `runId` as text (R-8, D-064), and gives one step per run per pass. A run that gives nothing (busy or drained) drops out of later passes (D-066). Writes `lastServed` from an `AtomicLong` turn counter after `tryClaim` returns, outside any run lock. `DispatchedStep(runId, stepId, attemptNumber)`.
- `api/DispatchController`, `DispatchedStepResponse`: `POST /claims` → `200` with `[{runId, stepId, attemptNumber}]` in claim order, possibly `[]`. Reuses `ClaimRequest`; a `runId` in the body is ignored.

## Tests added
529 tests in total, all green (48 new since slice 05); `ConcurrentDispatchTest` green 3 runs in a row.
- `DispatchServiceTest`: T-91 to T-93, T-95 to T-97 (U); T-97 is 200 seeded random runs with an NFR-22/NFR-23 oracle after every claim
- `ConcurrentDispatchTest`: T-94, T-98 · `RunServiceTryClaimTest`: T-94 (Run part), T-95 · `InMemoryRunRepositoryTest`: `runIds()`
- `DispatchApiTest`: T-91, T-95, T-96 (A), including the check order (review S-2) · `ArchitectureTest`: T-54 now names `DispatchService`
- Helpers in `application` tests: `RunLockHolder` (holds a run lock on another thread), `LogCapture` (captures `RunService` log lines)

## Deviations from plan
- None. Review S-1 was a doc gap, fixed by D-066 with no code change.

## Decisions made or changed
- New and active: D-063 (port `runIds()`, lock modes), D-064 (ties by `runId` as text), D-065 (turn order exact only between claims that do not overlap), D-066 (a run skipped as busy is out for the rest of that claim). Superseded: none.
- Ruling without a decision entry (no behaviour change): the assessment's claim order rule applies within one run; `POST /claims` is an addition where the assessment is silent (`research.md`, review N-4). Slice 07's README must state it.

## Next slice must know
- **Dispatch owns only turn order.** `DispatchService` holds no run and takes no lock; every step change still goes through `RunService.changeRun` and `Run.claim`. New dispatch behaviour (metrics, limits) goes in `DispatchService`, never in `RunService` (D-056: Dispatch → Run → Workflow).
- **Fairness is single-threaded; safety is not.** NFR-22/NFR-23 hold only between claims that do not overlap and when no other operation holds a ready run's lock at listing or trying (D-065, D-066). Slice 06 stress tests must check fairness with one claimer, and only safety (no step claimed twice, every run finishes) with many threads, as T-97 and T-98 do. Don't write a concurrent fairness assertion: it will be flaky by design.
- **Listing cost grows with runs ever started.** `runsWithRunnableSteps()` `tryLock`s every run, finished ones included, and `lastServed` keeps one entry per served run forever. Fine at NFR-9 sizes; slice 06's performance sanity check should time `POST /claims` with many finished runs and record the number, not optimise it.
- **Tests that see the whole store need a fresh context.** Claims from any run see every run, so `DispatchApiTest` and `RunIdSequenceTest` use `@DirtiesContext(BEFORE_EACH_TEST_METHOD)`. Golden scenario tests in slice 06 that use `POST /claims` need the same, or they pick up other tests' runs.
- **Making a run busy in a test:** use `RunLockHolder` rather than sleeps. For "between listed and claimed", `ConcurrentDispatchTest` uses a test-only `RunService` subclass (`ListingHookRunService`) whose `afterListing` hook runs after `runsWithRunnableSteps()`; copy that seam rather than adding hooks to production code.
- **Java.** `./mvnw test` still needs `JAVA_HOME=/opt/homebrew/opt/openjdk@21` on this Mac; without it the wrapper fails with "Unable to locate a Java Runtime".

## Open issues
- README must state the claim order ruling (the assessment's rule is per run; `POST /claims` orders runs by turns): slice 07 (review N-4).
