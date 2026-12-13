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
Slice 00 left a walking skeleton: the error model (`ErrorCode`, `DetailCode`, `ErrorDetail`, `DomainException`), the standard error body and `GlobalErrorHandler`, plus empty `application/` and `persistence/` packages. Nothing about workflows exists yet. This slice adds the definition records, a `DefinitionValidator` that collects every §4.1 problem and detects cycles with Kahn's algorithm, the `WorkflowDefinitionRepository` port with an in-memory `putIfAbsent` implementation, a thin application service, and `POST /workflows`. `priority` is required (D-029, which supersedes D-026 after this research was first reviewed), so the validator also reports `PRIORITY_REQUIRED`, a detail code the code does not have yet. An interview with the human settled most open questions (D-030 to D-036) and added `GET /workflows/{workflowName}` to the slice. A later audit of every active decision found five changes to make before planning and four items for later slices, see "Decision audit". They are proposals until the human approves them.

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
- D-036: `.` and `..` are rejected as names and step ids.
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
- T-27 (U): `/`, `\`, a space (inner or leading) or an accented letter in `workflowName` or `stepId`; exactly `.` or `..`; a blank value; all allowed characters, including `v1.2` → `INVALID_CHARACTER`; blank gets only its `..._REQUIRED` code; accepted unchanged (D-032, D-036)
- T-28 (A): `priority` or `maxAttempts` as `"10"`, `1.5`; `stepId` or a dependency as `123`; an unknown field at the top level; a misspelled `dependecies` in a step → 400 `MALFORMED_REQUEST`, nothing stored (D-030, D-035)
- T-29 (A): `GET /workflows/{workflowName}`: registered; unknown → 200, same body as the 201; 404 `WORKFLOW_NOT_FOUND` (D-033)

## Risks and open questions

### Decision audit (2026-12-13)
Every active decision was checked for soundness, scaling and SOLID. Claims marked "tested" come from a throwaway prototype on this project's versions, not from code in this repo. Nothing here changes a decision until the human approves it.

**Change before `/plan-slice` (slice 01)**

| ID | Decision | Problem | Proposed change |
|---|---|---|---|
| A-1 | D-031 | **Doesn't scale.** One detail per violation with no upper bound: a 1 MB body of empty steps produced a 99 MB response (tested). The NFR-7 body limit does not prevent this. | Return at most 100 details, and give the total in `message`. The validator counts further problems but doesn't store them. |
| A-2 | D-027, D-028 | **Breaks single responsibility and layering.** `domain/ErrorCode.java:9-15` holds HTTP concepts (`METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `ENDPOINT_NOT_FOUND`, `MALFORMED_REQUEST`) and `INTERNAL_ERROR`. The domain would change because the transport changes. ArchUnit can't see this, since it only checks imports. | Move those five to an enum in `api`. `ErrorCode` keeps business codes only. Response bodies stay the same. |
| A-3 | D-034 (open part) | Any code can construct a `WorkflowDefinition` and skip the validator. | Option A below. |
| A-4 | design §2 | `DefinitionValidator` has two reasons to change: the field rules and the graph algorithm. AGENTS.md asks for one. | Put Kahn's algorithm in its own `CycleDetector` class, called by the validator. No interface and no rule framework (YAGNI). |
| A-5 | D-010, D-021 | `maxAttempts` has no upper limit and retries are immediate. A high-priority step that always fails is offered first on every claim, so it can hold up the other steps almost forever. | Cap `maxAttempts` at 100, reported as `LIMIT_EXCEEDED`. |

Also add "Draft" to the spec §1 glossary, because AGENTS.md requires class names to use glossary terms.

**For later slices**

| ID | Decision | Problem | Pick up in |
|---|---|---|---|
| A-6 | D-003, design §4 | `withRunLock` creates the lock before it looks up the run, so every request with an unknown `runId` would leave a lock in memory forever. Create the lock when the run starts, and return 404 if there is none. | 02 |
| A-7 | D-015 | `run-N` comes from a counter in one process. With several instances, or after a restart with a database, ids collide. design §8.1 doesn't mention it. Fine for this version. Add a database sequence to §8.1. | 02 |
| A-8 | NFR-6 | `requestId` and `workerId` are limited to 128 characters, but no error code covers a value that is too long. `workerId` is also written to log lines, so a line break in it could forge an entry. | 02 and 03 |
| A-9 | D-003 | The application layer uses an in-process lock directly, a mild dependency inversion gap. It is acceptable because `withRunLock` is the only place to change, but design §8.1 should say that this method changes as well as the repositories. | 02 |

**Sound, with a known limit**

| Decision | Why it holds | Known limit |
|---|---|---|
| D-002 storage ports | Dependency inversion at a real boundary | Runs are never removed, so memory grows until restart |
| D-004, D-016 | Derived run status can't drift. Blocking visits each step once | None at 1,000 steps |
| D-005, D-006, D-033 | `putIfAbsent` and the idempotency map become unique constraints in SQL. After a lost `201`, a client can `GET` the definition | The run must be saved before its idempotency key becomes visible |
| D-018, D-019 | Documented, with leases as the next step | A worker can't tell a lost reply from a rejected completion |
| D-021, NFR-8 | Cycle detection took 2 ms at about 155,000 dependencies and 9 ms at 499,500, the most an acyclic graph can have (tested) | The 1 MB body limit is reached well before 1,000 × 1,000 dependencies |
| D-030, D-035 | Catch client mistakes early | A client using a new optional field fails against an older server during a rolling deploy |
| D-032, D-036 | One character rule, in one place | Loosening it later is easy, tightening it is not |

The other active decisions (D-001, D-007 to D-009, D-011 to D-014, D-017, D-020, D-022 to D-024, D-029) showed no design or scaling problem.

**A-3 options: keeping `WorkflowDefinition` always valid**

| Option | Pattern | For | Against |
|---|---|---|---|
| **A. Record, plus an ArchUnit rule that only `DefinitionValidator` calls its constructor (recommended)** | Parse, don't validate | The record holds data and the validator holds the rules. Keeps records. The rule passes on valid code and fails on misuse (tested) | Enforced by a test, not the compiler |
| B. Final class, package-private constructor | Static factory | Enforced by the compiler | Other `domain` classes can still call it. A database adapter in `persistence` couldn't rebuild stored definitions |
| C. The constructor runs all the rules | Self-validating value object | Can never be invalid | Mixes data and rules. If a rule is tightened later, stored definitions that break it can no longer be loaded |
| D. One class per rule | Specification / Strategy | Open/closed | Doesn't control who builds a definition. More structure than eleven fixed rules need |

Option A also fits the PostgreSQL path: the database adapter is added to the rule as a second allowed caller.

### Plan risks tested and closed
These are now instructions for the plan, not open risks.
- **Strict JSON (D-030, D-035):** three settings in `application.properties` (`spring.jackson.mapper.allow-coercion-of-scalars=false`, `spring.jackson.deserialization.accept-float-as-int=false`, `spring.jackson.deserialization.fail-on-unknown-properties=true`), plus a `JsonMapperBuilderCustomizer` bean that makes `LogicalType.Textual` fail on integer, float and boolean input. All wrong types and unknown fields returned 400, and the 17 existing tests still passed.
- **Test type:** use `@SpringBootTest` with `@AutoConfigureMockMvc` for the `/workflows` tests. A plain `@WebMvcTest` skips the bean and accepted `"stepId": 123`.
- **Null handling:** with `Integer` fields and plain lists in the DTO, missing and `null` values and `null` list entries reach the application as `null`. Do not use `List.copyOf` or `Set.copyOf` on draft data, because both throw on `null`.
- **Dependency order (D-034):** wrap a `LinkedHashSet`. `Set.copyOf` loses the order.
- **T-25:** 20 threads through MockMvc gave one 201 and nineteen 409s in 20 out of 20 repeats.
- **`MALFORMED_REQUEST` message:** reword `GlobalErrorHandler.java:29` to "Request body is not valid JSON, has wrong types, or has unknown fields", and update `MalformedRequestTest`, which checks the exact text.

### Accepted until slice 06
- There is no body size limit yet (NFR-7): a 20 MB request was accepted (tested).
- An encoded `/` or `\` in a URL gets Tomcat's HTML 400 page instead of the standard error body (tested).

### Resolved
- The design §5 conflict about `priority` and the T-16 scope question: D-029.
- Null steps and dependencies, limit scope, how errors combine, `details` format: D-031.
- Spaces and special characters in names: D-032. The names `.` and `..`: D-036.
- Unknown JSON fields: D-035.
- `Location` header: D-033, which also adds the GET endpoint.
- Validator input type and dependency order: D-034.
