# Status: updated at close of slice 02-start-run

Rewritten at the close of every slice. Keep it to about one page.

## Slices
| # | Slice | State | Tag |
|---|---|---|---|
| 00 | skeleton | ✅ done | `slice-00` |
| 01 | register | ✅ done | `slice-01` |
| 02 | start-run | ✅ done (PR open, tag on merge) | `slice-02` (on merge) |
| 03 | claim | ⏭ next | — |
| 04 | complete | not started | — |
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
  - Runs: `Run` (the aggregate), `StepState` (package-private), `StepStatus`, `RunStatus`, `RunSummary`.
  - Id rules: `IdRules` (blank and length checks).
  - Ports: `WorkflowDefinitionRepository`, `RunRepository`.
  - Errors: `ErrorCode` (business codes), `DetailCode` (spec §4.1, only in `details`), `ErrorDetail`, `DomainException`.
- `application/`:
  - `WorkflowService`, `RunService` (owns `withRunLock`), `StartedRun`.
  - `RunLocks`, `RunIdGenerator` (package-private).
- `persistence/`: `InMemoryWorkflowDefinitionRepository`, `InMemoryRunRepository`.
- `api/`:
  - `WorkflowController`, `RegisterWorkflowRequest`, `WorkflowResponse`.
  - `RunController`, `StartRunRequest`, `StartRunResponse`, `RunSummaryResponse`, `StatusNames` (JSON names of statuses).
  - `ErrorResponse`, `ApiErrorCode` (HTTP-level codes), `GlobalErrorHandler` (the single status table).
  - `JacksonConfig` (strict JSON), `WebConfig` (JSON whatever the `Accept` header says).
- Tests (`src/test/java/...`), 243, all green:
  - `ArchitectureTest` (T-01, T-09), `domain/DefinitionValidatorTest` (T-11 to T-23, T-26, T-27)
  - `domain/`: `RunTest` (T-36), `IdRulesTest` (T-33)
  - `application/`: `ConcurrentStartRunTest` (T-35), `RunServiceLockTest` (supporting)
  - `api/`: `HealthEndpointTest` (T-02), `MalformedRequestTest` (T-03), `FrameworkErrorTest` (T-04), `AcceptHeaderTest` (T-08), `WorkflowApiTest` (T-10, T-16, T-20, T-24, T-29), `ConcurrentRegistrationTest` (T-25), `StrictJsonTest` (T-28), `RunApiTest` (T-30 to T-34, T-36, T-37), `RunIdSequenceTest` (T-30, T-38), `GlobalErrorHandlerTest` and `StatusNamesTest` (supporting)
- Endpoints: `GET /actuator/health`, `POST /workflows`, `GET /workflows/{workflowName}`, `POST /workflows/{workflowName}/runs`, `GET /runs/{runId}`.

## Known gaps and deferred work
- Runs can be started and read, but not worked on: no claim (slice 03) and no complete (slice 04). Run status is always `running` until slice 05.
- Out-of-scope items are listed in spec §7.
- Slice 06, tracked as GitHub issues labelled `deferred`:
  - body size limit (NFR-7) with a standard-body error, and the D-027 gaps
  - request context in the `unexpected_error` log line, and a cap on the path echoed in `ENDPOINT_NOT_FOUND`
  - an encoded `/` or `\` in a URL gets Tomcat's HTML page
  - measure line coverage of `domain` (NFR-19)

## Next step
After the slice 02 PR is merged and tagged, start slice 03 in a fresh Claude Code session: `/research-slice 03-claim`. Read `docs/features/02-start-run/handoff.md` first.
