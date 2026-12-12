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
Slice 00 left a walking skeleton: the error model (`ErrorCode`, `DetailCode`, `ErrorDetail`, `DomainException`), the standard error body and `GlobalErrorHandler`, plus empty `application/` and `persistence/` packages. Nothing about workflows exists yet. This slice adds the definition records, a `DefinitionValidator` that collects every §4.1 problem and detects cycles with Kahn's algorithm, the `WorkflowDefinitionRepository` port with an in-memory `putIfAbsent` implementation, a thin application service, and `POST /workflows`. `priority` is required (D-029, which supersedes D-026 after this research was first reviewed), so the validator also reports `PRIORITY_REQUIRED`, a detail code the code does not have yet. An interview with the human settled most open questions (D-030 to D-035) and added `GET /workflows/{workflowName}` to the slice. Two questions are still open, see the end of this file.

## Relevant rules
- spec §1: glossary. Use "workflow definition", "step definition", `stepId`, `priority`, `maxAttempts`, `dependencies` in names.
- spec §2 (preamble): one error body `{code, message, details}`; `details` only for definition validation.
- spec §2.1: `POST /workflows`. `dependencies` missing or null means none; duplicates count as one. `priority` required, any int (D-029). `201` returns the stored definition (steps in request order, dependencies de-duplicated). `400 INVALID_WORKFLOW_DEFINITION` with all problems in `details`. `409 WORKFLOW_ALREADY_EXISTS`.
- spec §2.7: `GET /workflows/{workflowName}` → `200` with the stored definition, or `404 WORKFLOW_NOT_FOUND`.
- spec §4.1: the eleven detail codes (including `PRIORITY_REQUIRED`, D-029, and `INVALID_CHARACTER`, D-032) and their conditions. Self-dependency is reported only as `SELF_DEPENDENCY`; unknown dependencies are ignored for cycle detection.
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
- D-021: size limits; exceeding one is a 400 (`LIMIT_EXCEEDED` detail).
- D-024: register returns `201` with the stored definition.
- D-029: `priority` is required; missing or `null` → `PRIORITY_REQUIRED`. Supersedes D-026 (which had defaulted it to 0).
- D-030: wrong JSON types are `MALFORMED_REQUEST`, never converted.
- D-031: how problems combine, plus the order and `field` format of `details`.
- D-032: allowed characters in `workflowName` and `stepId`.
- D-033: `GET /workflows/{workflowName}` and the `Location` header.
- D-034: draft records go into the validator; dependencies keep request order.
- D-035: unknown JSON fields are `MALFORMED_REQUEST`.
- D-028 (from slice 00): §4.1 codes live in `DetailCode`; top-level codes in `ErrorCode`.
- AGENTS.md: `domain` has no Spring imports; `api` never calls `persistence`; repository interfaces live in `domain`, implementations in `persistence`; errors are `DomainException` with an `ErrorCode`; immutable records and unmodifiable collections.

No state-machine rules apply: this slice creates no runs or step states.

## What already exists in the code
- `src/main/java/com/kjhaveri/scheduler/domain/ErrorCode.java:8-16`: top-level codes, currently `MALFORMED_REQUEST` and the four D-027 framework codes. **Reuse; add** `INVALID_WORKFLOW_DEFINITION`, `WORKFLOW_ALREADY_EXISTS` and `WORKFLOW_NOT_FOUND`.
- `src/main/java/com/kjhaveri/scheduler/domain/DetailCode.java:8-18`: the original nine §4.1 codes. **Add** `PRIORITY_REQUIRED` (D-029) and `INVALID_CHARACTER` (D-032); the code does not have them yet.
- `src/main/java/com/kjhaveri/scheduler/domain/ErrorDetail.java:10-16`: record `(DetailCode code, String message, String field)`, `field` nullable. **Reuse** for each validation problem.
- `src/main/java/com/kjhaveri/scheduler/domain/DomainException.java:19-23`: constructor with `List<ErrorDetail>`, copied unmodifiable. **Reuse** for `INVALID_WORKFLOW_DEFINITION` (with details) and `WORKFLOW_ALREADY_EXISTS` (without).
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:32-42`: the single `ErrorCode → HttpStatus` table. **Must add** `INVALID_WORKFLOW_DEFINITION → 400` and `WORKFLOW_ALREADY_EXISTS → 409` and `WORKFLOW_NOT_FOUND → 404` in the same change.
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:52-55`: `DomainException` handler. **Reuse**; no new handler needed.
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:57-60`: unreadable JSON → `400 MALFORMED_REQUEST`. Applies to `POST /workflows` automatically (bad syntax, and wrong types and unknown fields once D-030 and D-035 are configured).
- `src/main/java/com/kjhaveri/scheduler/api/ErrorResponse.java:13-40`: standard body; `details` omitted when empty, `field` omitted when null. **Reuse.**
- `src/main/java/com/kjhaveri/scheduler/application/package-info.java:1-2` and `src/main/java/com/kjhaveri/scheduler/persistence/package-info.java:1-2`: empty packages. This slice puts the first classes in them.
- `src/main/resources/application.properties:1-2`: add the Jackson settings for D-030 and D-035 (see Risks).
- `src/test/java/com/kjhaveri/scheduler/ArchitectureTest.java:17-29`: T-01 rules. New classes must satisfy them (validator and records in `domain` with `java.*` only; controller must reach storage only through the application service).
- `src/test/java/com/kjhaveri/scheduler/api/GlobalErrorHandlerTest.java:24-25`: parameterised check that every `ErrorCode` has a status. Fails until the three new codes are mapped.
- `src/test/java/com/kjhaveri/scheduler/api/MalformedRequestTest.java:19-63`: T-03 uses a test-only echo controller because no real POST existed. Can stay as is; optionally a T-03 case against `POST /workflows` could be added.
- `pom.xml:27-42`: starters are webmvc, actuator, webmvc-test, ArchUnit. No `spring-boot-starter-validation`; the spec's validation is hand-written in the domain anyway, so none is needed.

## What this slice must add
- `DetailCode.PRIORITY_REQUIRED` (D-029) and `DetailCode.INVALID_CHARACTER` (D-032).
- `domain/StepDefinition`: record `(stepId, priority, maxAttempts, dependencies)`; dependencies unmodifiable and de-duplicated, request order kept.
- `domain/WorkflowDefinition`: record `(workflowName, List<StepDefinition> steps)`; steps unmodifiable, request order.
- `domain/DefinitionValidator`: takes a `WorkflowDefinitionDraft`, collects every §4.1 problem into `ErrorDetail`s, runs Kahn's algorithm over known non-self edges, throws `DomainException(INVALID_WORKFLOW_DEFINITION, …, details)` or returns a valid `WorkflowDefinition`. O(V + E).
- `domain/WorkflowDefinitionDraft` and `domain/StepDefinitionDraft`: records with nullable fields that the api DTO maps into (D-034).
- `domain/WorkflowDefinitionRepository`: port, at least an atomic "save if absent" and a lookup by name (used by the new GET, and by slice 02).
- `persistence/InMemoryWorkflowDefinitionRepository`: `ConcurrentHashMap`, `putIfAbsent`.
- `application/WorkflowService` (the name in design §1): find by name or `404 WORKFLOW_NOT_FOUND`; register = validate → save-if-absent → `409 WORKFLOW_ALREADY_EXISTS` on clash → return stored definition.
- `api/WorkflowController`: `POST /workflows`, request DTO with boxed nullable `Integer priority` / `Integer maxAttempts` and nullable lists, response DTO of the stored definition, `201` with `Location`. Also `GET /workflows/{workflowName}`.
- Strict Jackson configuration (D-030, D-035).
- `ErrorCode.INVALID_WORKFLOW_DEFINITION`, `WORKFLOW_ALREADY_EXISTS` and `WORKFLOW_NOT_FOUND`, with statuses 400, 409 and 404 in `GlobalErrorHandler.STATUS_BY_CODE`.
- Tests for T-10 to T-29 (unit tests for the validator, MockMvc tests for the endpoint, one concurrency test).

## Test-plan rows in scope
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
- T-23 (U): 1,001 steps; 1,001 distinct dependencies on one step; 129-char id or name; a limit exceeded plus another problem; 1,001 entries with 1,000 or fewer distinct → `LIMIT_EXCEEDED`, one per violation (D-021); the other problem is reported too; the last case has no `LIMIT_EXCEEDED` (D-031)
- T-24 (A): Register the same name twice → second gets 409 `WORKFLOW_ALREADY_EXISTS` (D-005)
- T-25 (C): 20 threads `POST /workflows` with the same name at once → exactly one 201, the rest 409
- T-26 (U): Diamond a→b, a→c, b→d, c→d → valid (no false cycle)
- T-27 (U): `/`, `\`, a space (inner or leading) or an accented letter in `workflowName` or `stepId`; a blank value; all allowed characters → `INVALID_CHARACTER`; blank gets only its `..._REQUIRED` code; accepted unchanged (D-032)
- T-28 (A): `priority` or `maxAttempts` as `"10"`, `1.5`; `stepId` or a dependency as `123`; an unknown field at the top level; a misspelled `dependecies` in a step → 400 `MALFORMED_REQUEST`, nothing stored (D-030, D-035)
- T-29 (A): `GET /workflows/{workflowName}`: registered; unknown → 200, same body as the 201; 404 `WORKFLOW_NOT_FOUND` (D-033)

## Risks and open questions

### Still open
1. **OPEN: how to keep `WorkflowDefinition` always valid.** A record's canonical constructor is as visible as the record, so any code can skip the validator. The human asked to keep this open and research it against SOLID and known design patterns.

   | Option | Pattern | For | Against |
   |---|---|---|---|
   | A. Record with basic guards, plus an ArchUnit rule that only `DefinitionValidator` calls its constructor | "Parse, don't validate": a draft goes in, a valid type comes out | Single responsibility: the record holds data, the validator holds the rules. Keeps records (AGENTS.md). The build fails on misuse. | Enforced by a test, not the compiler |
   | B. Final class with a package-private constructor | Static factory | The compiler blocks `api`, `application` and `persistence` | Other `domain` classes can still call it. More code, and not a record |
   | C. The record's constructor runs all the rules | Self-validating value object | Can never be invalid | Mixes data and rules in one type (weakens single responsibility). Still needs the draft to collect all errors |
   | D. A list of small rule classes inside the validator | Specification / Strategy | Open/closed: add a rule without editing others | Doesn't answer who may build a definition, so it only complements A to C. AGENTS.md (YAGNI) warns against generic frameworks |

   Current leaning: **A**, with each rule as a private method in the validator. ArchUnit 1.5.1 has the needed API (`constructors()…should().onlyBeCalled().byClassesThat()`, checked in the jar). `ArchitectureTest` already excludes test classes, so tests could still build definitions directly. To settle before or during `/plan-slice`.
2. **OPEN: the names `.` and `..`.** They pass the D-032 character rule, but many HTTP clients collapse them in URLs (`/workflows/..` becomes `/`), so such a workflow may be unreachable.

### Risks for the plan
- **Strict JSON (D-030) needs two kinds of configuration.** Tested with the project's Jackson 3.1.8:
  - Disabling `ALLOW_COERCION_OF_SCALARS` and `ACCEPT_FLOAT_AS_INT` rejects `"10"`, `""`, `1.5` and `1.0` for numbers. Boot exposes these under `spring.jackson.mapper` and `spring.jackson.deserialization`.
  - Text fields still turn `123` into `"123"` with those settings. That needs a coercion config for `LogicalType.Textual`, through a `JsonMapperBuilderCustomizer` bean.
  - `@WebMvcTest` does not include that customizer bean by default, so those tests must `@Import` it. Otherwise they run with looser JSON rules than the real app.
- **Unknown fields (D-035)** need `FAIL_ON_UNKNOWN_PROPERTIES`, which is off by default in Jackson 3 (tested). Boot exposes it under `spring.jackson.deserialization`.
- **The `MALFORMED_REQUEST` message** (`GlobalErrorHandler.java:29`) says "not valid JSON or has wrong types", which doesn't cover an unknown field. The plan should reword it and update `MalformedRequestTest`, which checks the exact text.
- **Nullable fields.** `priority` and `maxAttempts` must be `Integer` in the DTO. With `int`, a missing or `null` value fails as `MALFORMED_REQUEST` (tested) instead of `PRIORITY_REQUIRED` or `INVALID_MAX_ATTEMPTS`. T-15 and T-16 cover this.
- **Null elements.** `List.copyOf` and `Set.copyOf` throw on `null`, so the drafts must tolerate `null` entries in `steps` and `dependencies` (D-031). `Set.copyOf` also loses order, which D-034 needs.
- **T-25** runs real threads through MockMvc in the full application context, with a `CountDownLatch` start gate, three times before declaring done.
- **NFR-7 (1 MB body)** stays in slice 06.
- **Encoded slashes in URLs** still get Tomcat's HTML 400 page instead of the standard error body (tested). D-032 stops such names from being registered but doesn't change that page. It is one more gap for slice 06 to check alongside D-027.

### Resolved
- The design §5 conflict about `priority` and the T-16 scope question: D-029.
- Null steps and dependencies, limit scope, how errors combine, `details` format: D-031.
- Spaces and special characters in names: D-032.
- Unknown JSON fields: D-035.
- `Location` header: D-033, which also adds the GET endpoint.
- Validator input type and dependency order: D-034.
