# Progress: Claim from any run

Updated by the implement session after every step, so a new session can resume.

## Phase 1: Run platform: list runs, `runsWithRunnableSteps`, `tryClaim`
- [x] Tests written: `InMemoryRunRepositoryTest` (`runIds()`), `RunServiceTryClaimTest` (T-94 Run part, T-95 supporting, `tryClaim` save and log)
- [x] Code written: `RunRepository.runIds()`, `InMemoryRunRepository`, `RecordingRunRepository`, `RunService` lock mode, `runsWithRunnableSteps()`, `tryClaim`
- [x] `./mvnw test` green (490 tests)
- [x] Committed: `61e2203`

## Phase 2: `DispatchService`, turn order and passes
- [x] Tests written: `DispatchServiceTest` T-91 (U), T-92, T-93, T-95 (U), T-96 (U), T-97; `ArchitectureTest` T-54 update
- [x] Code written: `DispatchService`, `DispatchedStep`
- [x] `./mvnw test` green (502 tests; T-97 checked to fail when `lastServed` is not recorded)
- [x] Committed: `ec5ef43`

## Phase 3: Concurrency
- [x] Tests written: `ConcurrentDispatchTest` T-94, T-98
- [x] `ConcurrentDispatchTest` green 3 runs in a row (13 tests each; the busy-run test checked to time out if `tryClaim` waits)
- [x] `./mvnw test` green (515 tests). No production change needed.
- [x] Committed: `acb7b4a`

## Phase 4: `POST /claims`
- [x] Tests written: `DispatchApiTest` T-91 (A), T-95 (A), T-96 (A)
- [x] Code written: `DispatchController`, `DispatchedStepResponse`, `ClaimRequest` Javadoc
- [x] `./mvnw test` green (528 tests)
- [x] Committed: `a214a08`

## Notes for a resuming session
- Plan approved 2026-12-15. D-063 (port `runIds()` and lock mode), D-064 (ties by `runId` as text) and D-065 (NFR-23 holds for claims that do not overlap) are in decisions.md.

## Deviations from plan
- None. Two small choices inside the plan, for the review:
  - `DispatchService` reads each listed run's `lastServed` once into a private `Turn` record before sorting, so a concurrent claim changing `lastServed` cannot break the comparator's contract mid-sort. The comparator is still the private static one the plan names.
  - Test helpers added in `application` tests: `RunLockHolder` (holds a run lock on a helper thread, used by T-94 in two classes) and `LogCapture` (captures `RunService` log lines).
- For `/close-slice`: `RunIdSequenceTest`'s comment says it is "the only API test that expects exact run ids"; `DispatchApiTest` now does too. Left unchanged (outside the phase's listed changes).
