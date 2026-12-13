# Handoff: 01-register (register workflow definition)

## Built
- Endpoints: `POST /workflows` (201 with `Location`, 400, 409) and `GET /workflows/{workflowName}` (200, 404).
- `domain/DefinitionValidator.validate(WorkflowDefinitionDraft)`: returns a `WorkflowDefinition`, or throws with every problem found. Uses `CycleDetector` and `ValidationProblems` (both package-private).
- `domain/WorkflowDefinition(workflowName, List<StepDefinition> steps)` and `StepDefinition(stepId, priority, maxAttempts, Set<String> dependencies)`: always valid, deeply immutable.
- `domain/WorkflowDefinitionRepository`: `boolean saveIfAbsent(definition)`, `Optional<WorkflowDefinition> findByName(name)`. Implemented by `persistence/InMemoryWorkflowDefinitionRepository`.
- `application/WorkflowService`: `register(draft)`, `getWorkflow(workflowName)`.
- `api/ApiErrorCode`: HTTP-level codes, moved out of `domain/ErrorCode` (D-041).
- `api/JacksonConfig` and `api/WebConfig`: strict JSON, and JSON-only responses.

## Tests added
All green, 105 tests in total:
- `ArchitectureTest`: T-09
- `DefinitionValidatorTest`: T-11 to T-23, T-26, T-27
- `WorkflowApiTest`: T-10, T-16, T-20, T-24, T-29
- `ConcurrentRegistrationTest`: T-25
- `StrictJsonTest`: T-28
- `AcceptHeaderTest`: T-08

## Deviations from plan
- None during the six phases. The review added D-047 and D-048. All nine review findings are fixed.

## Decisions made or changed
- New and active: D-029 to D-031, D-033, D-034, D-037 to D-048.
- Superseded: D-021 (by D-039), D-026 (by D-029), D-032 and D-036 (by D-037), D-035 (by D-038).

## Next slice must know
- **Run ids in tests.** API test classes share one Spring context, so they share the storage and will share the run id counter. T-30 and T-38 expect `run-1` to `run-3`, so they need a fresh context or a lower-level test. Everywhere else, use a workflow name of your own and don't assume an id.
- **Unknown fields.** They are rejected by default. Run request records need `@JsonIgnoreProperties(ignoreUnknown = true)` (D-038), or the exercise's own example bodies fail.
- **Reading a definition.** `WorkflowService.getWorkflow` already throws `WORKFLOW_NOT_FOUND`. A run can keep the returned object as its snapshot without copying it.
- **Creating definitions in tests.** Go through `DefinitionValidator`. T-09 fails the build if other production code calls the constructors.
- **New error codes.** Add `REQUEST_ID_REQUIRED`, `ID_TOO_LONG` and `RUN_NOT_FOUND` to `ErrorCode`, and their statuses to `GlobalErrorHandler.STATUS_BY_CODE`. A test fails if a status is missing.
- **Request numbers** are boxed `Integer` in request records, so a missing value gets its own error code.
- **Test type.** Use `@SpringBootTest` with `@AutoConfigureMockMvc`. `@WebMvcTest` skips `JacksonConfig`, so strict JSON is off there.
- **Concurrency tests.** Copy the pattern in `ConcurrentRegistrationTest`: a ready latch, a start latch, and a check of who won.
- **Messages** don't repeat unvalidated client values (D-046).

## Open issues
- Slice 06: an encoded `/` or `\` in a URL gets Tomcat's HTML 400 page, not the standard error body.
- Slice 06: line coverage of `domain` (NFR-19, at least 90%) is not measured, and no slice in slices.md covers it.
- The body size limit (NFR-7) is still open from slice 00, already tracked as a GitHub issue.
