# Progress: Claim from any run

Updated by the implement session after every step, so a new session can resume.

## Phase 1: Run platform: list runs, `runsWithRunnableSteps`, `tryClaim`
- [x] Tests written: `InMemoryRunRepositoryTest` (`runIds()`), `RunServiceTryClaimTest` (T-94 Run part, T-95 supporting, `tryClaim` save and log)
- [x] Code written: `RunRepository.runIds()`, `InMemoryRunRepository`, `RecordingRunRepository`, `RunService` lock mode, `runsWithRunnableSteps()`, `tryClaim`
- [x] `./mvnw test` green (490 tests)
- [ ] Committed: `<hash>`

## Phase 2: `DispatchService`, turn order and passes
- [ ] Tests written: `DispatchServiceTest` T-91 (U), T-92, T-93, T-95 (U), T-96 (U), T-97; `ArchitectureTest` T-54 update
- [ ] Code written: `DispatchService`, `DispatchedStep`
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 3: Concurrency
- [ ] Tests written: `ConcurrentDispatchTest` T-94, T-98
- [ ] `ConcurrentDispatchTest` green 3 runs in a row
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 4: `POST /claims`
- [ ] Tests written: `DispatchApiTest` T-91 (A), T-95 (A), T-96 (A)
- [ ] Code written: `DispatchController`, `DispatchedStepResponse`, `ClaimRequest` Javadoc
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Notes for a resuming session
- Plan approved 2026-12-15. D-063 (port `runIds()` and lock mode), D-064 (ties by `runId` as text) and D-065 (NFR-23 holds for claims that do not overlap) are in decisions.md.

## Deviations from plan
- None yet.
