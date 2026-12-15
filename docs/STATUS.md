# Status: updated at close of slice 05b-claim-any-run

Rewritten at the close of every slice. Keep it to about one page.

## Slices
| # | Slice | State | Tag |
|---|---|---|---|
| 00 | skeleton | ✅ done | `slice-00` |
| 01 | register | ✅ done | `slice-01` |
| 02 | start-run | ✅ done | `slice-02` |
| 03 | claim | ✅ done | `slice-03` |
| 04 | complete | ✅ done | `slice-04` |
| 05 | blocking-run-status | ✅ done | `slice-05` |
| 05b | claim-any-run | ✅ done (PR open, tag on merge) | `slice-05b` (on merge) |
| 06 | hardening | ⏭ next | — |
| 07 | readme | not started | — |

## Pinned versions
- Java: 21. Homebrew `openjdk@21` 21.0.13.1, not on the default PATH. Run `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`.
- Spring Boot: 4.2.0 (`spring-boot-starter-parent`)
- Maven: 3.10.2 through the wrapper 3.3.4 (`only-script`, no jar committed)
- ArchUnit: 1.5.1 (`archunit-junit5`)
- Jackson: 3, the Boot 4 default. Annotations are still `com.fasterxml.jackson.annotation.*`.

## Codebase map
Base package `com.kjhaveri.scheduler` (`src/main/java/com/kjhaveri/scheduler/`):
- `domain/`:
  - Definitions: `WorkflowDefinition`, `StepDefinition`, and the unvalidated `WorkflowDefinitionDraft`, `StepDefinitionDraft`.
  - Validation: `DefinitionValidator`, `CycleDetector`, `ValidationProblems`.
  - Runs: `Run` (the aggregate: ready set, reverse dependency map, `claim`, `complete` with the T5 cascade, derived `status()`, `hasRunnableSteps()`, `version`), `StepState` (package-private, T1 to T5 with guards and `checkCan…` pre-checks), `StepStatus`, `RunStatus`, `RunSummary`.
  - Completions: `CompletionResult` (`success` / `fail`), `CompletionOutcome` (with `blockedStepIds`).
  - Claims: `ClaimOrder` (the claim order rule), `ClaimedStep`.
  - Id rules: `IdRules` (`checkRequestId`, `checkWorkerId`).
  - Ports: `WorkflowDefinitionRepository`, `RunRepository` (`createIfAbsent`, `findById`, `findLock`, `save`, `runIds`).
  - Errors: `ErrorCode` (business codes), `DetailCode` (spec §4.1, only in `details`), `ErrorDetail`, `DomainException`.
- `application/`:
  - `WorkflowService`, `RunService` (`startRun`, `getSummary`, `claim`, `complete`, `runsWithRunnableSteps`, `tryClaim`; private `changeRun`, which saves and logs under the lock (D-061), and `withRunLock`, both with a wait or skip `LockMode`, D-063), `StartedRun`.
  - `DispatchService` (claim from any run: `lastServed` map, turn counter, passes; D-058, D-064 to D-066), `DispatchedStep`.
  - `RunIdGenerator`, `TransitionLog` (both package-private; blocked lines per D-062).
- `persistence/`: `InMemoryWorkflowDefinitionRepository`, `InMemoryRunRepository` (run and lock in one entry, D-057; stores runs by reference).
- `api/`:
  - `WorkflowController`, `RegisterWorkflowRequest`, `WorkflowResponse`.
  - `RunController`, `StartRunRequest`, `StartRunResponse`, `RunSummaryResponse`, `ClaimRequest`, `ClaimedStepResponse`, `CompleteRequest`, `CompletionResponse`, `StatusNames`.
  - `DispatchController`, `DispatchedStepResponse` (reuses `ClaimRequest`).
  - `ErrorResponse`, `ApiErrorCode` (HTTP-level codes), `GlobalErrorHandler` (the single status table).
  - `JacksonConfig` (strict JSON), `WebConfig` (JSON whatever the `Accept` header says).
- Tests (`src/test/java/...`), 529, all green:
  - `ArchitectureTest` (T-01, T-09, T-54)
  - `domain/`: `DefinitionValidatorTest` (T-11 to T-23, T-26, T-27), `RunTest` (T-36), `IdRulesTest` (T-33, T-47), `RunClaimTest` (T-40 to T-45, T-50, T-52, T-53), `ClaimOrderTest` (T-41, T-50), `RunCompleteTest` (T-60 to T-70, T-74, T-75), `RunBlockingTest` (T-80 to T-83, T-85, T-88, T-90), `RunStatusTest` (T-84 to T-86), `RunCompleteAtomicityTest` (state-machine §5), `CompletionResultTest` (T-67), `StepStateTest`; helpers `ReadinessOracle` (I-1 to I-8, I-10, I-11), `TestWorkflows`
  - `application/`: `ConcurrentStartRunTest` (T-35), `ConcurrentClaimTest` (T-49), `ConcurrentCompleteTest` (T-72), `ConcurrentDispatchTest` (T-94, T-98), `DispatchServiceTest` (T-91 to T-93, T-95 to T-97), `RunServiceClaimTest` (T-48), `RunServiceTryClaimTest` (T-94, T-95), `RunServiceCompleteTest` (T-70), `RunServiceLogTest` (T-76, T-81, T-88), `RunServiceLockTest`, `TransitionLogTest`; helpers `RecordingRunRepository`, `RunLockHolder`, `LogCapture`
  - `persistence/`: `InMemoryRunRepositoryTest` (T-48, `runIds`)
  - `api/`: `HealthEndpointTest` (T-02), `MalformedRequestTest` (T-03), `FrameworkErrorTest` (T-04), `AcceptHeaderTest` (T-08), `WorkflowApiTest` (T-10, T-16, T-20, T-24, T-29), `ConcurrentRegistrationTest` (T-25), `StrictJsonTest` (T-28), `RunApiTest` (T-30 to T-34, T-36, T-37, T-84, T-85, T-89), `RunIdSequenceTest` (T-30, T-38), `ClaimApiTest` (T-46 to T-48, T-51, T-87), `CompleteApiTest` (T-64 to T-71, T-73), `DispatchApiTest` (T-91, T-95, T-96), `GlobalErrorHandlerTest` and `StatusNamesTest` (supporting)
- Endpoints: `GET /actuator/health`, `POST /workflows`, `GET /workflows/{workflowName}`, `POST /workflows/{workflowName}/runs`, `GET /runs/{runId}`, `POST /runs/{runId}/claims`, `POST /claims`, `POST /runs/{runId}/steps/{stepId}/completions`.

## Known gaps and deferred work
- Runs now finish: a final failure blocks its dependents transitively, and run status is `succeeded` or `failed` once nothing can progress.
- Workers can claim from any run (`POST /claims`). Turn order is exact only between claims that do not overlap, and a run busy at listing or trying sits out that claim (D-065, D-066). Listing looks at every run ever started (D-063); slice 06 should time it.
- Out-of-scope items are listed in spec §7.
- Tracked as GitHub issues labelled `deferred`, all slice 06: body size limit (NFR-7) with a standard-body error, and the D-027 gaps (#2); request context in the `unexpected_error` log line, and a cap on the path echoed in `ENDPOINT_NOT_FOUND` (#3); an encoded `/` or `\` in a URL gets Tomcat's HTML page (#5); measure line coverage of `domain`, NFR-19 (#6).
- Slice 07: the README must state that the assessment's claim order rule is per run (slice 05b review N-4; GitHub issue labelled `deferred`).
- Slice 05b review nit N-3 (a local variable name) is listed on its pull request; N-1, N-2, N-4 and N-5 were handled at close.

## Next step
After the slice 05b PR is merged and tagged, start slice 06 in a fresh Claude Code session: `/research-slice 06-hardening`. Read `docs/features/05b-claim-any-run/handoff.md` first.
