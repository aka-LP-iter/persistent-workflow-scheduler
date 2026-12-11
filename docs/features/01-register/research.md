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
Slice 00 left a walking skeleton: the error model (`ErrorCode`, `DetailCode`, `ErrorDetail`, `DomainException`), the standard error body and `GlobalErrorHandler`, plus empty `application/` and `persistence/` packages. Nothing about workflows exists yet. This slice adds the definition records, a `DefinitionValidator` that collects every §4.1 problem and detects cycles with Kahn's algorithm, the `WorkflowDefinitionRepository` port with an in-memory `putIfAbsent` implementation, a thin application service, and `POST /workflows`. The main risks are the input shape the domain validator receives (the api DTO cannot cross into `domain`), JSON null/missing handling under Jackson 3, and one test-plan row (T-16) whose ordering half depends on slice 03 code. One minor doc-to-doc conflict about priority validation is listed below.

## Relevant rules
- spec §1: glossary. Use "workflow definition", "step definition", `stepId`, `priority`, `maxAttempts`, `dependencies` in names.
- spec §2 (preamble): one error body `{code, message, details}`; `details` only for definition validation.
- spec §2.1: `POST /workflows`. `priority` any int, optional, default 0. `dependencies` missing or null means none; duplicates count as one. `201` returns the stored definition (steps in request order, dependencies de-duplicated). `400 INVALID_WORKFLOW_DEFINITION` with all problems in `details`. `409 WORKFLOW_ALREADY_EXISTS`.
- spec §4.1: the nine detail codes and their conditions. Self-dependency is reported only as `SELF_DEPENDENCY`; unknown dependencies are ignored for cycle detection.
- spec NFR-5: at most 1,000 steps per workflow, 1,000 dependencies per step.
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
- D-026: missing `priority` defaults to 0 (supersedes D-025).
- D-028 (from slice 00): §4.1 codes live in `DetailCode`; top-level codes in `ErrorCode`.
- AGENTS.md: `domain` has no Spring imports; `api` never calls `persistence`; repository interfaces live in `domain`, implementations in `persistence`; errors are `DomainException` with an `ErrorCode`; immutable records and unmodifiable collections.

No state-machine rules apply: this slice creates no runs or step states.

## What already exists in the code
- `src/main/java/com/kjhaveri/scheduler/domain/ErrorCode.java:8-16`: top-level codes, currently `MALFORMED_REQUEST` and the four D-027 framework codes. **Reuse; add** `INVALID_WORKFLOW_DEFINITION` and `WORKFLOW_ALREADY_EXISTS`.
- `src/main/java/com/kjhaveri/scheduler/domain/DetailCode.java:8-18`: all nine §4.1 codes already present. **Reuse as is.**
- `src/main/java/com/kjhaveri/scheduler/domain/ErrorDetail.java:10-16`: record `(DetailCode code, String message, String field)`, `field` nullable. **Reuse** for each validation problem.
- `src/main/java/com/kjhaveri/scheduler/domain/DomainException.java:19-23`: constructor with `List<ErrorDetail>`, copied unmodifiable. **Reuse** for `INVALID_WORKFLOW_DEFINITION` (with details) and `WORKFLOW_ALREADY_EXISTS` (without).
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:32-42`: the single `ErrorCode → HttpStatus` table. **Must add** `INVALID_WORKFLOW_DEFINITION → 400` and `WORKFLOW_ALREADY_EXISTS → 409` in the same change.
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:52-55`: `DomainException` handler. **Reuse**; no new handler needed.
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:57-60`: unreadable JSON → `400 MALFORMED_REQUEST`. Applies to `POST /workflows` automatically (wrong types, bad syntax).
- `src/main/java/com/kjhaveri/scheduler/api/ErrorResponse.java:13-40`: standard body; `details` omitted when empty, `field` omitted when null. **Reuse.**
- `src/main/java/com/kjhaveri/scheduler/application/package-info.java:1-2` and `src/main/java/com/kjhaveri/scheduler/persistence/package-info.java:1-2`: empty packages. This slice puts the first classes in them.
- `src/main/resources/application.properties:1-2`: nothing to change expected.
- `src/test/java/com/kjhaveri/scheduler/ArchitectureTest.java:17-29`: T-01 rules. New classes must satisfy them (validator and records in `domain` with `java.*` only; controller must reach storage only through the application service).
- `src/test/java/com/kjhaveri/scheduler/api/GlobalErrorHandlerTest.java:24-25`: parameterised check that every `ErrorCode` has a status. Fails until the two new codes are mapped.
- `src/test/java/com/kjhaveri/scheduler/api/MalformedRequestTest.java:19-63`: T-03 uses a test-only echo controller because no real POST existed. Can stay as is; optionally a T-03 case against `POST /workflows` could be added.
- `pom.xml:27-42`: starters are webmvc, actuator, webmvc-test, ArchUnit. No `spring-boot-starter-validation`; the spec's validation is hand-written in the domain anyway, so none is needed.

## What this slice must add
- `domain/StepDefinition`: record `(stepId, priority, maxAttempts, dependencies)`; dependencies unmodifiable and de-duplicated, request order kept.
- `domain/WorkflowDefinition`: record `(workflowName, List<StepDefinition> steps)`; steps unmodifiable, request order.
- `domain/DefinitionValidator`: takes the raw (possibly null/invalid) input, collects every §4.1 problem into `ErrorDetail`s, runs Kahn's algorithm over known non-self edges, throws `DomainException(INVALID_WORKFLOW_DEFINITION, …, details)` or returns a valid `WorkflowDefinition`. O(V + E).
- A domain-side input shape for the validator (raw step/definition data with nullable fields) that the api DTO maps into. Exact form is a plan decision (see open questions).
- `domain/WorkflowDefinitionRepository`: port, at least an atomic "save if absent" and a lookup by name (lookup needed by slice 02).
- `persistence/InMemoryWorkflowDefinitionRepository`: `ConcurrentHashMap`, `putIfAbsent`.
- `application/WorkflowDefinitionService` (name to be fixed in the plan): validate → save-if-absent → `409 WORKFLOW_ALREADY_EXISTS` on clash → return stored definition.
- `api/WorkflowController`: `POST /workflows`, request DTO with boxed nullable `Integer priority` / `Integer maxAttempts` and nullable lists, response DTO of the stored definition, `201`.
- `ErrorCode.INVALID_WORKFLOW_DEFINITION` and `ErrorCode.WORKFLOW_ALREADY_EXISTS`, with statuses 400 and 409 in `GlobalErrorHandler.STATUS_BY_CODE`.
- Tests for T-10 to T-26 (unit tests for the validator, MockMvc tests for the endpoint, one concurrency test).

## Test-plan rows in scope
- T-10 (A): valid definition (spec §6 `model-publish`) → 201, stored definition returned.
- T-11 (U): `workflowName` missing; blank → `WORKFLOW_NAME_REQUIRED`.
- T-12 (U): `steps` missing; `[]` → `EMPTY_STEPS`.
- T-13 (U): `stepId` missing; blank → `STEP_ID_REQUIRED`.
- T-14 (U): two steps with the same `stepId` → `DUPLICATE_STEP_ID`.
- T-15 (U): `maxAttempts` 0; -1; missing → `INVALID_MAX_ATTEMPTS`.
- T-16 (U): `priority` missing → accepted, stored as 0; orders after priority 1 and before -1 (D-026).
- T-17 (U): dependency on an unknown step → `UNKNOWN_DEPENDENCY`.
- T-18 (U): self-dependency → `SELF_DEPENDENCY` only, not also `DEPENDENCY_CYCLE`.
- T-19 (U): cycles a↔b; a→b→c→a; a cycle not reachable from any root → `DEPENDENCY_CYCLE`.
- T-20 (U+A): three different problems → all three in `details`, 400 `INVALID_WORKFLOW_DEFINITION`.
- T-21 (U): same dependency listed twice → accepted, stored once (D-014).
- T-22 (U): negative priority → accepted (D-013).
- T-23 (U): 1,001 steps; 1,001 dependencies on one step; 129-char id or name → `LIMIT_EXCEEDED`.
- T-24 (A): same name registered twice → second gets 409 `WORKFLOW_ALREADY_EXISTS`.
- T-25 (C): 20 threads register the same name → exactly one 201, the rest 409.
- T-26 (U): diamond a→b, a→c, b→d, c→d → valid.

## Risks and open questions
- **CONFLICT (doc vs doc, minor):** `docs/design.md` §5 step 1 says validation checks "`maxAttempts`, `priority`, limits, …". Under D-026 (Active), `priority` is optional, any `int`, defaults to 0, and has no §4.1 detail code, so there is nothing to validate about it. The wording looks left over from the superseded D-025, and D-026's **Affects** list does not include design.md. Not resolved here; the human should decide whether design §5 needs a wording fix (via a decision entry or as a sync to D-026).
- **T-16 ordering half needs slice 03 code.** "Orders after a step with priority 1 and before one with -1" is claim ordering (`ClaimSelector`, T-41, slice 03). In slice 01 only "accepted, stored as 0" can be tested directly. The plan must choose: test only the stored value now and cover ordering in slice 03, or add something to slice 01 that is out of scope per `slices.md` ("Not doing: runs"). Flag for the human.
- **Validator input type.** `domain` cannot see api DTOs (T-01), and `WorkflowDefinition` is meant to be "always valid", so the validator needs a separate domain-side raw input with nullable fields. Also, Java records have a public canonical constructor, so "built only through the validator" cannot be enforced strictly by the compiler. The plan should pick the approach (e.g. a raw input record, and package-private construction or validating compact constructors).
- **Jackson 3 null handling.** Missing `priority` / `maxAttempts` must reach the validator as "missing", so DTO fields must be boxed (`Integer`). With primitive `int`, missing `maxAttempts` would become 0 (still the right code, wrong reason), and explicit `null` may raise `MALFORMED_REQUEST` if Jackson 3 fails on nulls for primitives. Worth a test either way.
- **Unspecified inputs.** The spec does not say what happens with: a `null` element inside `steps` (`"steps": [null]`); a `null` or blank entry inside `dependencies`; `"priority": null` (treat as missing → 0, or malformed?); leading/trailing spaces in `stepId` (blank check presumably uses `isBlank()`, but is `" a"` stored as is?). The plan should decide, and any behaviour choice needs a decision entry.
- **Limit scope.** NFR-6 says "IDs and names up to 128 characters". It is unclear whether this applies to entries in `dependencies` (an over-long dependency id is also necessarily unknown, so it would produce two details). Also unclear whether one `LIMIT_EXCEEDED` per violation or one in total is expected; T-23 only requires the code to appear.
- **Interaction of errors.** Should duplicate step ids, unknown and self dependencies still be checked when the step count exceeds 1,000? Running all checks is still O(V + E), so collecting everything is allowed by NFR-8, but the plan should state it. Likewise, with duplicate `stepId`s the graph is ambiguous for cycle detection; the plan should state whether cycle detection is skipped or runs on the first occurrence.
- **`details` content not fully specified.** The `field` format (e.g. `steps[2].maxAttempts`), detail ordering, and whether a duplicated dependency reported as unknown appears once or twice are not in the spec. Tests will pin whatever the plan chooses, so the plan should choose explicitly. Deterministic ordering fits NFR-13.
- **Dependency ordering in the stored definition.** design §2 says `Set<String> dependencies`; D-024 requires the response to show dependencies de-duplicated, but not in which order. An insertion-ordered set (request order, first occurrence) keeps responses deterministic (NFR-13).
- **201 response headers.** The spec does not ask for a `Location` header. None is planned unless the human wants one.
- **T-25 level.** "20 threads register the same name" can run against the application service or through MockMvc. AGENTS.md requires real threads with a `CountDownLatch` start gate, run three times before declaring done.
- **NFR-7 (1 MB body)** is listed for reading but deferred to slice 06 by the slice 00 handoff and the open GitHub issue. Not in this slice.
