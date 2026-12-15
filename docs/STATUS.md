# Status: updated at close of slice 03-claim

Rewritten at the close of every slice. Keep it to about one page.

## Slices
| # | Slice | State | Tag |
|---|---|---|---|
| 00 | skeleton | ✅ done | `slice-00` |
| 01 | register | ✅ done | `slice-01` |
| 02 | start-run | ✅ done | `slice-02` |
| 03 | claim | ✅ done (PR open, tag on merge) | `slice-03` (on merge) |
| 04 | complete | ⏭ next | — |
| 05 | blocking-run-status | not started | — |
| 05b | claim-any-run | not started | — |
| 06 | hardening | not started | — |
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
  - Runs: `Run` (the aggregate: ready set, `claim`, `version`), `StepState` (package-private, T1), `StepStatus`, `RunStatus`, `RunSummary`.
  - Claims: `ClaimOrder` (the claim order rule), `ClaimedStep`.
  - Id rules: `IdRules` (`checkRequestId`, `checkWorkerId`).
  - Ports: `WorkflowDefinitionRepository`, `RunRepository` (`createIfAbsent`, `findById`, `findLock`, `save`).
  - Errors: `ErrorCode` (business codes), `DetailCode` (spec §4.1, only in `details`), `ErrorDetail`, `DomainException`.
- `application/`:
  - `WorkflowService`, `RunService` (`startRun`, `getSummary`, `claim`; private `changeRun` and `withRunLock`), `StartedRun`.
  - `RunIdGenerator`, `TransitionLog` (both package-private).
- `persistence/`: `InMemoryWorkflowDefinitionRepository`, `InMemoryRunRepository` (run and lock in one entry, D-057).
- `api/`:
  - `WorkflowController`, `RegisterWorkflowRequest`, `WorkflowResponse`.
  - `RunController`, `StartRunRequest`, `StartRunResponse`, `RunSummaryResponse`, `ClaimRequest`, `ClaimedStepResponse`, `StatusNames`.
  - `ErrorResponse`, `ApiErrorCode` (HTTP-level codes), `GlobalErrorHandler` (the single status table).
  - `JacksonConfig` (strict JSON), `WebConfig` (JSON whatever the `Accept` header says).
- Tests (`src/test/java/...`), 340, all green:
  - `ArchitectureTest` (T-01, T-09, T-54)
  - `domain/`: `DefinitionValidatorTest` (T-11 to T-23, T-26, T-27), `RunTest` (T-36), `IdRulesTest` (T-33, T-47), `RunClaimTest` (T-40 to T-45, T-50, T-52, T-53), `ClaimOrderTest` (T-41, T-50), `StepStateTest`; helpers `ReadinessOracle`, `TestWorkflows`
  - `application/`: `ConcurrentStartRunTest` (T-35), `ConcurrentClaimTest` (T-49), `RunServiceClaimTest` (T-48), `RunServiceLockTest`, `TransitionLogTest`
  - `persistence/`: `InMemoryRunRepositoryTest` (T-48)
  - `api/`: `HealthEndpointTest` (T-02), `MalformedRequestTest` (T-03), `FrameworkErrorTest` (T-04), `AcceptHeaderTest` (T-08), `WorkflowApiTest` (T-10, T-16, T-20, T-24, T-29), `ConcurrentRegistrationTest` (T-25), `StrictJsonTest` (T-28), `RunApiTest` (T-30 to T-34, T-36, T-37), `RunIdSequenceTest` (T-30, T-38), `ClaimApiTest` (T-46 to T-48, T-51), `GlobalErrorHandlerTest` and `StatusNamesTest` (supporting)
- Endpoints: `GET /actuator/health`, `POST /workflows`, `GET /workflows/{workflowName}`, `POST /workflows/{workflowName}/runs`, `GET /runs/{runId}`, `POST /runs/{runId}/claims`.

## Known gaps and deferred work
- Steps can be claimed but not completed (slice 04), so a claimed step stays `in_progress`. Run status is always `running` until slice 05. No claim from any run until slice 05b.
- Out-of-scope items are listed in spec §7.
- Tracked as GitHub issues labelled `deferred`:
  - Slice 04: order of `step_transition` log lines across threads (logged after the lock is released).
  - Slice 06: body size limit (NFR-7) with a standard-body error, and the D-027 gaps; request context in the `unexpected_error` log line, and a cap on the path echoed in `ENDPOINT_NOT_FOUND`; an encoded `/` or `\` in a URL gets Tomcat's HTML page; measure line coverage of `domain` (NFR-19).

## Next step
After the slice 03 PR is merged and tagged, start slice 04 in a fresh Claude Code session: `/research-slice 04-complete`. Read `docs/features/03-claim/handoff.md` first.
