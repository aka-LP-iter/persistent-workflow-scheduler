# Status: after slice 09-presentation (closed, pull request to open)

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
| 05b | claim-any-run | ✅ done | `slice-05b` |
| 06 | hardening | ✅ done | `slice-06` |
| 07 | readme | ✅ done | `slice-07` |
| 08 | run-restore | ✅ done (skipped research, plan and progress phases; accepted by the human for this post-submission fix, review S-2) | `slice-08` (on merge) |
| 09 | presentation | ✅ done (docs only; skipped research, plan and progress phases at the human's choice; stacked on slice 08) | `slice-09` (on merge) |
| — | none planned | ⏭ no slice left in `docs/slices.md` | — |

## Pinned versions
- Java: 21. Homebrew `openjdk@21` 21.0.13.1, not on the default PATH. Run `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`.
- Spring Boot: 4.2.0 (`spring-boot-starter-parent`)
- Maven: 3.10.2 through the wrapper 3.3.4 (`only-script`, no jar committed)
- ArchUnit: 1.5.1 (`archunit-junit5`)
- Jackson: 3, the Boot 4 default. Annotations are still `com.fasterxml.jackson.annotation.*`.
- JaCoCo: 0.8.16 (`jacoco.version`); `check` runs in `./mvnw test`, `domain` line coverage ≥ 90 % (measured 99.77 %). Report: `target/site/jacoco/index.html`.
- Tomcat: 11.0.27 (through Boot). `ContainerErrorReportValve` depends on it (D-070).

## Codebase map
`README.md` (slice 07, reorganised in slice 09): at a glance, quick start, how it works and architecture (Mermaid diagrams), API, curl walk-through (folded), storage and consistency today, scaling in production (topology, today-vs-production table, staged path), assumptions, trade-offs, tests, layout. It mirrors `tradeoffs.md`, spec §2 and §4, and design §8; keep them in step. Diagrams in README, design §1 and §8, and state-machine §2 are Mermaid.

Base package `com.kjhaveri.scheduler` (`src/main/java/com/kjhaveri/scheduler/`):
- `domain/`:
  - Definitions: `WorkflowDefinition`, `StepDefinition`, and the unvalidated `WorkflowDefinitionDraft`, `StepDefinitionDraft`.
  - Validation: `DefinitionValidator`, `CycleDetector`, `ValidationProblems`.
  - Runs: `Run` (the aggregate: ready set, reverse dependency map, `claim`, `complete` with the T5 cascade, derived `status()`, `hasRunnableSteps()`, `version`, `snapshot()` and `restore`, D-072), `RunSnapshot`, `StepState` (package-private, T1 to T5 with guards and `checkCan…` pre-checks), `StepStatus`, `RunStatus`, `RunSummary`.
  - Completions: `CompletionResult` (`success` / `fail`), `CompletionOutcome` (with `blockedStepIds`).
  - Claims: `ClaimOrder` (the claim order rule), `ClaimedStep`.
  - Id rules: `IdRules` (`checkRequestId`, `checkWorkerId`).
  - Ports: `WorkflowDefinitionRepository`, `RunRepository` (`createIfAbsent`, `exists`, `runIds`, `read`, `update`, `LockMode`; the store holds the lock, D-072).
  - Errors: `ErrorCode` (business codes), `DetailCode` (spec §4.1, only in `details`), `ErrorDetail`, `DomainException`.
- `application/`:
  - `WorkflowService`, `RunService` (takes a `MeterRegistry`; `startRun`, `getSummary`, `claim`, `complete`, `runsWithRunnableSteps`, `tryClaim`; private `changeRun` over `repository.update`, which saves and then logs under the lock (D-061), and `withRunLock` over `repository.read`, both with a wait or skip `LockMode`, D-063, D-072), `StartedRun`.
  - `DispatchService` (claim from any run: `lastServed` map, turn counter, passes; D-058, D-064 to D-066), `DispatchedStep`.
  - `RunIdGenerator`, `TransitionLog` (both package-private; blocked lines per D-062), `LogValues` (public escaping, shared with `api`), `RunMetrics` (counters, D-071).
- `persistence/`: `InMemoryWorkflowDefinitionRepository`, `InMemoryRunRepository` (run and lock in one entry; stores runs by reference; `findLock` public for tests only, not on the port; D-072).
- `api/`:
  - `WorkflowController`, `RegisterWorkflowRequest`, `WorkflowResponse`.
  - `RunController`, `StartRunRequest`, `StartRunResponse`, `RunSummaryResponse`, `ClaimRequest`, `ClaimedStepResponse`, `CompleteRequest`, `CompletionResponse`, `StatusNames`.
  - `DispatchController`, `DispatchedStepResponse` (reuses `ClaimRequest`).
  - `ErrorResponse`, `ApiErrorCode` (HTTP-level codes, incl. `BODY_TOO_LARGE`, `REQUEST_REJECTED`), `GlobalErrorHandler` (the single status table, fixed messages).
  - `RequestBodyLimit`, `RequestBodyTooLargeException` (1 MB, D-067), `ApiErrorController` (`/error`, D-069), `ContainerErrorReportValve` (Tomcat rejections, D-070).
  - `JacksonConfig` (strict JSON), `WebConfig` (JSON whatever the `Accept` header says; installs the valve).
- Tests (`src/test/java/...`), 844, all green:
  - `ArchitectureTest` (T-01, T-09, T-54)
  - `domain/`: `DefinitionValidatorTest` (T-11 to T-23, T-26, T-27), `RunTest` (T-36), `IdRulesTest` (T-33, T-47), `RunClaimTest` (T-40 to T-45, T-50, T-52, T-53), `ClaimOrderTest` (T-41, T-50), `RunCompleteTest` (T-60 to T-70, T-74, T-75), `RunBlockingTest` (T-80 to T-83, T-85, T-88, T-90), `RunStatusTest` (T-84 to T-86), `RunCompleteAtomicityTest` (state-machine §5), `CompletionResultTest` (T-67), `StepStateTest`, `RunRandomizedTest` (T-104, T-113), `RunRestoreTest` (T-113, T-114); helpers `ReadinessOracle` (public; I-1 to I-11), `TestWorkflows`
  - `application/`: `ConcurrentStartRunTest` (T-35), `ConcurrentClaimTest` (T-49), `ConcurrentCompleteTest` (T-72), `ConcurrentDispatchTest` (T-94, T-98), `DispatchServiceTest` (T-91 to T-93, T-95 to T-97), `RunServiceClaimTest` (T-48), `RunServiceTryClaimTest` (T-94, T-95), `RunServiceCompleteTest` (T-70), `RunServiceLogTest` (T-76, T-81, T-88, T-106), `RunServiceLockTest`, `TransitionLogTest`, `ConcurrentStressTest` (T-103), `PerformanceSanityTest` (T-107), `RunMetricsTest` (T-108), `SnapshotStoreTest` (T-115); helpers `RecordingRunRepository`, `SnapshotRunRepository` (keeps only snapshots, D-072), `RunLockHolder`, `LogCapture`
  - `persistence/`: `InMemoryRunRepositoryTest` (T-48, T-116, `runIds`)
  - `api/`: `HealthEndpointTest` (T-02), `MalformedRequestTest` (T-03), `FrameworkErrorTest` (T-04, T-110), `AcceptanceScenarioTest` (T-100 to T-102), `BodySizeLimitTest` (T-105), `ContainerErrorTest` (T-105, T-111, T-112; real Tomcat), `ContainerErrorReportValveTest` (T-111), `FrameworkGapTest` (T-112), `MetricsTest` (T-108), `AcceptHeaderTest` (T-08), `WorkflowApiTest` (T-10, T-16, T-20, T-24, T-29), `ConcurrentRegistrationTest` (T-25), `StrictJsonTest` (T-28), `RunApiTest` (T-30 to T-34, T-36, T-37, T-84, T-85, T-89), `RunIdSequenceTest` (T-30, T-38), `ClaimApiTest` (T-46 to T-48, T-51, T-87), `CompleteApiTest` (T-64 to T-71, T-73), `DispatchApiTest` (T-91, T-95, T-96), `GlobalErrorHandlerTest` and `StatusNamesTest` (supporting)
- Endpoints: `GET /actuator/health`, `POST /workflows`, `GET /workflows/{workflowName}`, `POST /workflows/{workflowName}/runs`, `GET /runs/{runId}`, `POST /runs/{runId}/claims`, `POST /claims`, `POST /runs/{runId}/steps/{stepId}/completions`.

## Known gaps and deferred work
- State is in memory only (D-002); no leases or timeouts (D-018). A database adapter needs no domain change (D-072), but only a test-only snapshot store proves it (T-115); no real adapter exists. The README's production section says what replaces them (design §8).
- `GET /workflows/a;b` answers as for `a` (Spring strips matrix parameters): issue #18, labelled `deferred`; stated in the README as known behaviour.
- `docs/spec.md` §7 claims `design.md` covers every out-of-scope item; it has nothing on cancelling runs or a UI (slice 07 open issue, GitHub issue labelled `deferred`).
- Slice 07 review should-fix S-1, S-2 and nits N-1, N-3 (README wording) are listed on the slice 07 pull request.
- Listing for a claim from any run grows with runs ever started (D-063): 10,000 finished runs make it about 3 to 4 times slower (T-107, still well under NFR-9). Recorded, not tuned.
- Out-of-scope items are listed in spec §7.

## Next step
Merge the slice 08 pull request and tag `slice-08`, then the slice 09 pull request (stacked on 08) and tag `slice-09`. No slice remains in `docs/slices.md`. Any further work (for example a real database adapter, design §8.1) starts by adding a slice to `docs/slices.md` and a decision entry, then `/research-slice <NN-name>`. Read `docs/features/09-presentation/handoff.md` and `docs/features/08-run-restore/handoff.md` first.
