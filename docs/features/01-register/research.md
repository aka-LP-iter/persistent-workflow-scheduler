---
slice: 01-register
phase: research
git_commit: 64bc52b
date: 2026-12-10
status: draft
---

# Research: 01-register (register workflow definition)

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
Slice 00 left a walking skeleton: the error model (`ErrorCode`, `DetailCode`, `ErrorDetail`, `DomainException`), the standard error body and `GlobalErrorHandler`, plus empty `application/` and `persistence/` packages. Nothing about workflows exists yet. This slice adds the definition records, a `DefinitionValidator` that collects every §4.1 problem and detects cycles with Kahn's algorithm, the `WorkflowDefinitionRepository` port with an in-memory `putIfAbsent` implementation, a thin application service, and `POST /workflows`. `priority` is required (D-029, which supersedes D-026 after this research was first reviewed), so the validator also reports `PRIORITY_REQUIRED`, a detail code the code does not have yet. An interview with the human settled most open questions (D-030 to D-036) and added `GET /workflows/{workflowName}` to the slice. A later audit and a review against the original exercise replaced four decisions and added more (D-037 to D-045). Nothing is left open.

## Relevant rules
- spec §1: glossary. Use "workflow definition", "step definition", `stepId`, `priority`, `maxAttempts`, `dependencies` in names.
- spec §2 (preamble): one error body `{code, message, details}`; `details` only for definition validation.
- spec §2.1: `POST /workflows`. `dependencies` missing or null means none; duplicates count as one. `priority` required, any int (D-029). `201` returns the stored definition (steps in request order, dependencies de-duplicated). `400 INVALID_WORKFLOW_DEFINITION` with up to 100 problems in `details` (D-040). `409 WORKFLOW_ALREADY_EXISTS`.
- spec §2.7: `GET /workflows/{workflowName}` → `200` with the stored definition, or `404 WORKFLOW_NOT_FOUND`.
- spec §4.1: the eleven detail codes (including `PRIORITY_REQUIRED`, D-029, and `INVALID_CHARACTER`, D-037) and their conditions. Self-dependency is reported only as `SELF_DEPENDENCY`; unknown dependencies are ignored for cycle detection.
- spec NFR-5: at most 1,000 steps per workflow, 1,000 distinct dependencies per step.
- spec NFR-6: IDs and names up to 128 characters (`maxCount` is a slice 03 concern).
- spec NFR-7: body up to 1 MB. Deferred to slice 06 by the slice 00 handoff; not built here.
- spec NFR-8: validation including cycle detection is O(steps + dependencies).
- spec NFR-2 (supporting): registering is thread-safe. Exercised by T-25.
- design §2: `StepDefinition` record (`stepId`, `priority`, `maxAttempts`, `Set<String> dependencies`); `WorkflowDefinition` record (name + ordered steps), "built only through the validator, so it is always valid"; `DefinitionValidator` class.
- design §3: `InMemoryWorkflowDefinitionRepository` backed by `ConcurrentHashMap<String, WorkflowDefinition>`; `putIfAbsent` makes duplicate registration atomic.
- design §5: validation step 1 collects all field/graph errors; step 2 is Kahn's algorithm over known, non-self edges; leftover steps → `DEPENDENCY_CYCLE`, message lists remaining step ids.
- D-005: duplicate name → `409 WORKFLOW_ALREADY_EXISTS`, no overwrite, no versioning.
- D-009: empty or missing `steps` → `EMPTY_STEPS`.
- D-013: priority any `int`, negative allowed, higher first.
- D-014: duplicate dependency entries are one dependency, not an error; stored de-duplicated.
- D-024: register returns `201` with the stored definition.
- D-029: `priority` is required; missing or `null` → `PRIORITY_REQUIRED`. Supersedes D-026 (which had defaulted it to 0).
- D-030: wrong JSON types are `MALFORMED_REQUEST`, never converted.
- D-031: how problems combine, plus the order and `field` format of `details`.
- D-033: `GET /workflows/{workflowName}` and the `Location` header.
- D-034: draft records go into the validator; dependencies keep request order.
- D-037: allowed characters, including inner spaces. Replaces D-032 and D-036.
- D-038: unknown fields rejected only by `POST /workflows`. Replaces D-035.
- D-039: size limits. Replaces D-021.
- D-040: at most 100 details, with the total in `message`.
- D-041: HTTP-level error codes move to `api/ApiErrorCode`.
- D-042: only `DefinitionValidator` builds definitions. `CycleDetector` is its own class.
- D-043: no updates to a definition. Versioning is designed in design §8.5, not built.
- D-028 (from slice 00): §4.1 codes live in `DetailCode`; top-level codes in `ErrorCode`.
- AGENTS.md: `domain` has no Spring imports; `api` never calls `persistence`; repository interfaces live in `domain`, implementations in `persistence`; errors are `DomainException` with an `ErrorCode`; immutable records and unmodifiable collections.

No state-machine rules apply: this slice creates no runs or step states.

## What already exists in the code
- `src/main/java/com/kjhaveri/scheduler/domain/ErrorCode.java:8-16`: top-level codes, currently `MALFORMED_REQUEST` and the four D-027 framework codes. **Reuse; add** `INVALID_WORKFLOW_DEFINITION`, `WORKFLOW_ALREADY_EXISTS` and `WORKFLOW_NOT_FOUND`. **Move** the five existing codes to `api/ApiErrorCode` (D-041).
- `src/main/java/com/kjhaveri/scheduler/domain/DetailCode.java:8-18`: the original nine §4.1 codes. **Add** `PRIORITY_REQUIRED` (D-029) and `INVALID_CHARACTER` (D-037); the code does not have them yet.
- `src/main/java/com/kjhaveri/scheduler/domain/ErrorDetail.java:10-16`: record `(DetailCode code, String message, String field)`, `field` nullable. **Reuse** for each validation problem.
- `src/main/java/com/kjhaveri/scheduler/domain/DomainException.java:19-23`: constructor with `List<ErrorDetail>`, copied unmodifiable. **Reuse** for `INVALID_WORKFLOW_DEFINITION` (with details) and `WORKFLOW_ALREADY_EXISTS` (without).
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:32-42`: the single `ErrorCode → HttpStatus` table. **Must add** `INVALID_WORKFLOW_DEFINITION → 400` and `WORKFLOW_ALREADY_EXISTS → 409` and `WORKFLOW_NOT_FOUND → 404` in the same change.
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:52-55`: `DomainException` handler. **Reuse**; no new handler needed.
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:57-60`: unreadable JSON → `400 MALFORMED_REQUEST`. Applies to `POST /workflows` automatically (bad syntax, and wrong types and unknown fields once D-030 and D-038 are configured).
- `src/main/java/com/kjhaveri/scheduler/api/ErrorResponse.java:13-40`: standard body; `details` omitted when empty, `field` omitted when null. **Reuse.**
- `src/main/java/com/kjhaveri/scheduler/application/package-info.java:1-2` and `src/main/java/com/kjhaveri/scheduler/persistence/package-info.java:1-2`: empty packages. This slice puts the first classes in them.
- `src/main/resources/application.properties:1-2`: add the Jackson settings for D-030 and D-038 (see Risks).
- `src/test/java/com/kjhaveri/scheduler/ArchitectureTest.java:17-29`: T-01 rules. New classes must satisfy them (validator and records in `domain` with `java.*` only; controller must reach storage only through the application service).
- `src/test/java/com/kjhaveri/scheduler/api/GlobalErrorHandlerTest.java:24-25`: parameterised check that every `ErrorCode` has a status. Fails until the three new codes are mapped.
- `src/test/java/com/kjhaveri/scheduler/api/MalformedRequestTest.java:19-63`: T-03 uses a test-only echo controller because no real POST existed. Can stay as is; optionally a T-03 case against `POST /workflows` could be added.
- `pom.xml:27-42`: starters are webmvc, actuator, webmvc-test, ArchUnit. No `spring-boot-starter-validation`; the spec's validation is hand-written in the domain anyway, so none is needed.

## What this slice must add
- `DetailCode.PRIORITY_REQUIRED` (D-029) and `DetailCode.INVALID_CHARACTER` (D-037).
- `domain/StepDefinition`: record `(stepId, priority, maxAttempts, dependencies)`; dependencies unmodifiable and de-duplicated, request order kept.
- `domain/WorkflowDefinition`: record `(workflowName, List<StepDefinition> steps)`; steps unmodifiable, request order.
- `domain/DefinitionValidator`: takes a `WorkflowDefinitionDraft`, collects every §4.1 problem into `ErrorDetail`s, calls `CycleDetector`, throws `DomainException(INVALID_WORKFLOW_DEFINITION, …, details)` or returns a valid `WorkflowDefinition`. O(V + E).
- `domain/WorkflowDefinitionDraft` and `domain/StepDefinitionDraft`: records with nullable fields that the api DTO maps into (D-034).
- `domain/CycleDetector`: Kahn's algorithm over known, non-self edges (D-042).
- `api/ApiErrorCode`: the five HTTP-level codes moved out of `domain/ErrorCode` (D-041). `GlobalErrorHandler` and its tests change with it.
- An ArchUnit rule for D-042 (T-09).
- `domain/WorkflowDefinitionRepository`: port, at least an atomic "save if absent" and a lookup by name (used by the new GET, and by slice 02).
- `persistence/InMemoryWorkflowDefinitionRepository`: `ConcurrentHashMap`, `putIfAbsent`.
- `application/WorkflowService` (the name in design §1): find by name or `404 WORKFLOW_NOT_FOUND`; register = validate → save-if-absent → `409 WORKFLOW_ALREADY_EXISTS` on clash → return stored definition.
- `api/WorkflowController`: `POST /workflows`, request DTO with boxed nullable `Integer priority` / `Integer maxAttempts` and nullable lists, response DTO of the stored definition, `201` with `Location`. Also `GET /workflows/{workflowName}`.
- Strict Jackson configuration (D-030, D-038).
- `ErrorCode.INVALID_WORKFLOW_DEFINITION`, `WORKFLOW_ALREADY_EXISTS` and `WORKFLOW_NOT_FOUND`, with statuses 400, 409 and 404 in `GlobalErrorHandler.STATUS_BY_CODE`.
- Tests for T-09 to T-29 (unit tests for the validator, MockMvc tests for the endpoint, one concurrency test).

## Test-plan rows in scope
- T-09 (U): ArchUnit: only `DefinitionValidator` calls the constructors of `WorkflowDefinition` and `StepDefinition` (D-042) → rule passes
- T-10 (A): Valid definition (the spec §6 example) → 201, stored definition returned, `Location: /workflows/model-publish` (D-033)
- T-11 (U): `workflowName` missing; blank `"  "` → `WORKFLOW_NAME_REQUIRED`
- T-12 (U): `steps` missing; `[]` → `EMPTY_STEPS` (D-009)
- T-13 (U): `stepId` missing; blank; `null` element in `steps` → `STEP_ID_REQUIRED`; the `null` element also gets `PRIORITY_REQUIRED` and `INVALID_MAX_ATTEMPTS` (D-031)
- T-14 (U): Two steps with the same `stepId`; the same plus a cycle → `DUPLICATE_STEP_ID`; no `DEPENDENCY_CYCLE` (D-031)
- T-15 (U): `maxAttempts` 0; -1; missing → `INVALID_MAX_ATTEMPTS`
- T-16 (U+A): `priority` missing; `null` → `PRIORITY_REQUIRED` in `details`, 400 `INVALID_WORKFLOW_DEFINITION`, nothing stored (D-029)
- T-17 (U): Dependency on a step not in the definition; `null` or blank entry; the same unknown entry twice → `UNKNOWN_DEPENDENCY`; the repeated entry is reported once (D-031)
- T-18 (U): Step depends on itself → `SELF_DEPENDENCY` only, not also `DEPENDENCY_CYCLE`
- T-19 (U): Cycles: a↔b; a→b→c→a; a cycle not reachable from any root → `DEPENDENCY_CYCLE`
- T-20 (U+A): Definition with three different problems → all three in `details`, in request order with indexed `field` paths (D-031), 400 `INVALID_WORKFLOW_DEFINITION`
- T-21 (U): Step lists the same dependency twice → accepted; stored once, in order of first occurrence (D-014, D-034)
- T-22 (U): Negative priority → accepted (D-013)
- T-23 (U): 1,001 steps; 1,001 distinct dependencies on one step; 129-char id or name; a limit exceeded plus another problem; 1,001 entries with 1,000 or fewer distinct; more than 100 problems → `LIMIT_EXCEEDED`, one per violation (D-039); the other problem is reported too; no `LIMIT_EXCEEDED` for the 1,001 entries (D-031); exactly 100 details and the total in `message` (D-040)
- T-24 (A): Register the same name twice → second gets 409 `WORKFLOW_ALREADY_EXISTS` (D-005)
- T-25 (C): 20 threads `POST /workflows` with the same name at once → exactly one 201, the rest 409
- T-26 (U): Diamond a→b, a→c, b→d, c→d → valid (no false cycle)
- T-27 (U): In `workflowName` or `stepId`: `/`, `\`, a leading or trailing space, a tab, an accented letter, exactly `.` or `..`; a blank value; `my workflow`, `v1.2` and all allowed characters → `INVALID_CHARACTER`; blank gets only its `..._REQUIRED` code; accepted unchanged (D-037)
- T-28 (A): `priority` or `maxAttempts` as `"10"`, `1.5`; `stepId` or a dependency as `123`; an unknown field at the top level; a misspelled `dependecies` in a step → 400 `MALFORMED_REQUEST`, nothing stored (D-030, D-038)
- T-29 (A): `GET /workflows/{workflowName}`: registered; registered as `my workflow`, using the returned `Location`; unknown → 200, same body as the 201, for both; 404 `WORKFLOW_NOT_FOUND` (D-033, D-037)

## Risks and open questions
No open questions. Each earlier one is settled by a decision, and each plan risk was tested.

### Review against the original exercise (2026-12-13)
The human's copy of the exercise was read in full and every decision was compared with it. Every required operation, rule and validation in it is covered by spec.md. Four of our decisions refused input the exercise allows, so they changed:

| Was | Conflict with the exercise | Now |
|---|---|---|
| D-035: unknown fields rejected everywhere | Its example requests carry `runId`, `stepId` and `workflowName` in the body, and they got 400 (tested) | D-038 |
| D-021: `maxCount` above 100 rejected | `maxCount` only has to be greater than 0 | D-039 |
| D-032, D-036: no spaces in names | A name is invalid only if missing or blank | D-037 |

`docs/tradeoffs.md` lists where we still go beyond the exercise, plus the trade-off and production path of every active decision.

### Decision audit (2026-12-13)
| Finding | Outcome |
|---|---|
| Unlimited `details`: a 1 MB request produced a 99 MB response (tested) | D-040 |
| HTTP-level codes inside `domain/ErrorCode` break single responsibility | D-041, refactored in this slice |
| Any code could build a `WorkflowDefinition`. The validator also held the graph algorithm | D-042. The ArchUnit rule passed on valid code and failed on misuse (tested) |
| Cap `maxAttempts` at 100 | **Withdrawn.** The exercise sets no maximum, and the argument was overstated: while the failing step is `in_progress`, other workers are offered the other steps. Recorded as a trade-off in D-039 |
| Updating definitions: version now, or block during active runs | D-043 |
| A lock was kept for every unknown `runId` | D-044, slice 02 |
| `run-N` ids repeat across instances | design §8.1 |
| No error code for a long `requestId` or `workerId`, and log forging through `workerId` | D-045, slices 02 to 04 |

Options compared for D-042: a class with a package-private constructor would stop a database adapter from rebuilding stored definitions. Rules in the record's constructor would make old definitions unloadable once a rule is tightened. One class per rule is more structure than eleven fixed rules need.

Cycle detection took 9 ms on 499,500 dependencies, the most an acyclic 1,000-step graph can have (tested).

### Plan risks tested and closed
These are now instructions for the plan, not open risks.
- **Strict JSON (D-030, D-038):** three settings in `application.properties` (`spring.jackson.mapper.allow-coercion-of-scalars=false`, `spring.jackson.deserialization.accept-float-as-int=false`, `spring.jackson.deserialization.fail-on-unknown-properties=true`), plus a `JsonMapperBuilderCustomizer` bean that makes `LogicalType.Textual` fail on integer, float and boolean input. All wrong types and unknown fields returned 400, and the 17 existing tests still passed.
- **Unknown fields on run endpoints (D-038, later slices):** `@JsonIgnoreProperties(ignoreUnknown = true)` on the request type accepts extra fields while wrong types still get 400.
- **Test type:** use `@SpringBootTest` with `@AutoConfigureMockMvc` for the `/workflows` tests. A plain `@WebMvcTest` skips the bean and accepted `"stepId": 123`.
- **Null handling:** with `Integer` fields and plain lists in the DTO, missing and `null` values and `null` list entries reach the application as `null`. Do not use `List.copyOf` or `Set.copyOf` on draft data, because both throw on `null`.
- **Dependency order (D-034):** wrap a `LinkedHashSet`. `Set.copyOf` loses the order.
- **T-25:** 20 threads through MockMvc gave one 201 and nineteen 409s in 20 out of 20 repeats.
- **`MALFORMED_REQUEST` message:** reword `GlobalErrorHandler.java:29` to "Request body is not valid JSON, has wrong types, or has unknown fields", and update `MalformedRequestTest`, which checks the exact text.

### Accepted until slice 06
- There is no body size limit yet (NFR-7): a 20 MB request was accepted (tested).
- An encoded `/` or `\` in a URL gets Tomcat's HTML 400 page instead of the standard error body (tested).
