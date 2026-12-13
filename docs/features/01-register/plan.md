---
slice: 01-register
phase: plan
based_on: docs/features/01-register/research.md
git_commit: e288cf1
date: 2026-12-13
status: draft
---

# Plan: 01-register (register workflow definition)

## Overview
This slice lets a client register a workflow definition with `POST /workflows` and read it back with `GET /workflows/{workflowName}`. An invalid definition is rejected with every problem listed (first 100). Wrong JSON types and unknown fields are rejected, and two simultaneous registrations of one name store exactly one.

## Current state
- The error model and `GlobalErrorHandler` exist (research.md, "What already exists in the code").
- `domain/ErrorCode.java:8-16` holds only HTTP-level codes. They move to `api` (D-041).
- `domain/DetailCode.java:8-18` lacks `PRIORITY_REQUIRED` and `INVALID_CHARACTER`.
- `application/` and `persistence/` are empty. Nothing about workflows exists.
- 17 tests are green. Run Maven as `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`.

## What we're NOT doing
- Runs (slices.md "Not doing"): no `Run`, `StepState`, `RunStatus`, `RunRepository`, `RunLocks` or run endpoints.
- No `@JsonIgnoreProperties(ignoreUnknown = true)`. The run endpoints that need it arrive in slices 02 to 04 (D-038).
- No updating, versioning, deleting or listing of definitions (D-043).
- No body size limit and no standard body for Tomcat's own 400 page. Both are accepted until slice 06 (research.md).
- No performance test (slice 06) and no README text (slice 07).
- No `spring-boot-starter-validation`, no rule framework, and no interface except the repository port (D-042, YAGNI).

## Approach
This follows design §2, §3, §5 and §6.

```
WorkflowController ─ RegisterWorkflowRequest.toDraft() ─▶ WorkflowService.register(draft)
                                                            ├─ DefinitionValidator.validate(draft) → WorkflowDefinition, or 400
                                                            │     └─ CycleDetector
                                                            └─ WorkflowDefinitionRepository.saveIfAbsent → false: 409
```

| Package | New classes |
|---|---|
| `domain` | `StepDefinition`, `WorkflowDefinition`, `StepDefinitionDraft`, `WorkflowDefinitionDraft`, `DefinitionValidator`, `ValidationProblems` (package-private), `CycleDetector`, `WorkflowDefinitionRepository` (port) |
| `application` | `WorkflowService` |
| `persistence` | `InMemoryWorkflowDefinitionRepository` |
| `api` | `ApiErrorCode`, `WorkflowController`, `RegisterWorkflowRequest`, `WorkflowResponse`, `JacksonConfig` |

The validator is built up over phases 2 to 4. No endpoint uses it until phase 5, so a half-complete validator is never reachable.

## Phase 1: Split the error codes (D-041)
A refactor. Response bodies do not change.

**Changes**
- `api/ApiErrorCode.java` (new): `MALFORMED_REQUEST`, `ENDPOINT_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `INTERNAL_ERROR`.
- `domain/ErrorCode.java`: remove those five and add `INVALID_WORKFLOW_DEFINITION`. Update the Javadoc.
- `api/GlobalErrorHandler.java`: still one table, now `Map<Enum<?>, HttpStatus>` built with `Map.ofEntries`. Overloads `statusFor(ErrorCode)` and `statusFor(ApiErrorCode)` read it, so no other enum can be passed. Add `INVALID_WORKFLOW_DEFINITION → 400`. The framework handlers use `ApiErrorCode`.

**Tests first**
- `api/GlobalErrorHandlerTest` (supporting, no test ID): the "has an HTTP status" check runs for both enums. The two `DomainException` tests use `INVALID_WORKFLOW_DEFINITION` instead of `MALFORMED_REQUEST`.
- T-03 and T-04 tests stay unchanged. They prove the refactor is safe.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `domain/ErrorCode` has no HTTP-level code

## Phase 2: Definition types and field rules
**Changes**
- `domain/DetailCode.java`: add `PRIORITY_REQUIRED` and `INVALID_CHARACTER`.
- `domain/StepDefinitionDraft.java`: `(String stepId, Integer priority, Integer maxAttempts, List<String> dependencies)`. `domain/WorkflowDefinitionDraft.java`: `(String workflowName, List<StepDefinitionDraft> steps)`. Every field, list element and dependency entry may be `null`, so never call `List.copyOf` or `Set.copyOf` on them.
- `domain/StepDefinition.java`: `(String stepId, int priority, int maxAttempts, Set<String> dependencies)`. The compact constructor stores `Collections.unmodifiableSet(new LinkedHashSet<>(dependencies))`, which keeps request order (D-034).
- `domain/WorkflowDefinition.java`: `(String workflowName, List<StepDefinition> steps)`, with `List.copyOf(steps)`.
- `domain/ValidationProblems.java` (package-private): collects `ErrorDetail`s in the order added and builds the `DomainException`. Message: `Workflow definition has 1 problem` / `Workflow definition has 3 problems`.
- `domain/DefinitionValidator.java`: `WorkflowDefinition validate(WorkflowDefinitionDraft draft)`.
  - A `null` step is replaced by an all-`null` `StepDefinitionDraft` first, so the rules need no special case (D-031).
  - Order: `workflowName`, `steps`, then each step: `stepId`, `priority`, `maxAttempts` (P-1 below).
  - A blank name or id gets only its `..._REQUIRED` code.
  - Character rule: the whole value matches `[A-Za-z0-9._ -]+`, does not start or end with a space, and is not `.` or `..`. Do not use one regex with a repeated group for the inner spaces: Java matches those recursively, and a very long value can overflow the stack.
  - `DUPLICATE_STEP_ID` uses a `HashSet` of the ids seen so far.

**Tests first**
- `domain/DefinitionValidatorTest`: T-11, T-12, T-13, T-14 (duplicate only), T-15, T-16 (unit part), T-22, T-27. Each asserts the code and the `field`.
- `ArchitectureTest`: T-09. Use `accessTargetWhere`, because `callConstructor` does not catch `WorkflowDefinition::new` (tested while planning):

```java
noClasses().that().doNotHaveFullyQualifiedName(DefinitionValidator.class.getName())
    .should().accessTargetWhere(targetOwner(belongToAnyOf(WorkflowDefinition.class, StepDefinition.class))
        .and(target(name(JavaConstructor.CONSTRUCTOR_NAME))))
    .as("T-09 only DefinitionValidator creates definitions");
```

**Success criteria**
- [ ] `./mvnw test` green
- [ ] T-09 shown to fail on a deliberate `new WorkflowDefinition(...)` and on a deliberate `WorkflowDefinition::new` (neither committed)

## Phase 3: Dependency rules and cycles
**Changes**
- `domain/CycleDetector.java`: `List<String> findStepsInOrBehindCycle(Map<String, Set<String>> dependenciesByStepId)`. Kahn's algorithm, O(V + E), returning leftover ids in the map's iteration order. It knows nothing about drafts or error codes. Precondition: every dependency is a key of the map, and no step lists itself.
- `domain/DefinitionValidator.java`:
  - First pass collects all non-blank `stepId`s. A dependency on an id that appears later in the list must not be reported as unknown.
  - Per step, after `maxAttempts`: walk the dependencies once, skipping entries already seen in this step. Use a `HashSet`, which allows `null`. `null`, blank or not a known id → `UNKNOWN_DEPENDENCY`. Equal to its own `stepId` → `SELF_DEPENDENCY`. `field` is the index of the first occurrence.
  - After all steps: unless there was a `DUPLICATE_STEP_ID`, build a `LinkedHashMap` graph of known, non-self edges and call `CycleDetector`. Steps without an id are left out. Leftover steps → one `DEPENDENCY_CYCLE` with no `field`, and a message that lists them in request order.

**Tests first**
- `domain/DefinitionValidatorTest`: T-14 (duplicate plus a cycle), T-17, T-18, T-19, T-20 (unit part: exact codes, order and `field` paths), T-21 (order checked with `containsExactly`), T-26.
- Supporting cases: a dependency on a step defined later is valid; a cycle is still reported next to an unrelated field problem.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] No step or dependency is visited more than a constant number of times (NFR-8, by reading the code)

## Phase 4: Size limits and the cap on details
**Changes**
- `domain/DefinitionValidator.java`: constants `MAX_STEPS = 1_000`, `MAX_DEPENDENCIES_PER_STEP = 1_000`, `MAX_ID_LENGTH = 128`. `LIMIT_EXCEEDED` goes on `workflowName`, `steps`, `steps[i].stepId` or `steps[i].dependencies`. Dependencies are counted after removing duplicates. The other checks still run (D-031).
- `domain/ValidationProblems.java`: `MAX_REPORTED = 100`. Store the first 100 and only count the rest. When capped, the message ends with `; the first 100 are listed` (D-040).

**Tests first**
- `domain/DefinitionValidatorTest`: T-23, one test per case in the row:
  - exactly at each limit is accepted (1,000 steps, 1,000 distinct dependencies, 128 characters); one over is rejected
  - a limit problem plus another problem gives both
  - 1,001 entries with at most 1,000 distinct are accepted
  - 40 `null` steps give 120 problems: exactly 100 details, and `120` in the message

**Success criteria**
- [ ] `./mvnw test` green

## Phase 5: Storage, service and endpoints
**Changes**
- `domain/ErrorCode.java`: add `WORKFLOW_ALREADY_EXISTS` and `WORKFLOW_NOT_FOUND`. `GlobalErrorHandler`: map them to 409 and 404.
- `domain/WorkflowDefinitionRepository.java`: `boolean saveIfAbsent(WorkflowDefinition definition)` and `Optional<WorkflowDefinition> findByName(String workflowName)`.
- `persistence/InMemoryWorkflowDefinitionRepository.java`: `@Repository`, `ConcurrentHashMap`, `putIfAbsent(...) == null`.
- `application/WorkflowService.java`: `@Service`, repository injected through the constructor. It creates its own `DefinitionValidator`, which is pure and has one implementation, so no bean configuration is needed.
  - `register(draft)`: validate, then `saveIfAbsent`, then `409` on `false`. An invalid definition is a 400 even if its name is taken.
  - `getWorkflow(workflowName)`: the definition, or `404`.
- `api/RegisterWorkflowRequest.java`: record with nested `Step`, boxed `Integer` fields and nullable lists. `toDraft()` keeps `null` elements (`stream().map(...).toList()` allows them).
- `api/WorkflowResponse.java`: record with nested `Step`, built from a `WorkflowDefinition`.
- `api/WorkflowController.java`:
  - `POST /workflows` → `201` with `Location` from `UriComponentsBuilder.fromPath("/workflows/{workflowName}").encode().buildAndExpand(name).toUri()`. This gives `/workflows/my%20workflow` (tested while planning).
  - `GET /workflows/{workflowName}` → `200`.

**Tests first**
- `api/WorkflowApiTest` with `@SpringBootTest` and `@AutoConfigureMockMvc`, because `@WebMvcTest` skips the bean from phase 6. T-10, T-16 (API part), T-20 (API part), T-24, T-29. "Nothing stored" is checked with a `GET` that returns 404.
- `api/ConcurrentRegistrationTest`: T-25. 20 threads behind a `CountDownLatch`, each sending a different `priority`. Exactly one 201 and nineteen 409s, and the `GET` body equals the winner's body, which proves no loser overwrote it.
- The Spring context, and so the storage, is shared between test classes. Every test uses its own workflow name, and only T-10 uses `model-publish`.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `./mvnw test -Dtest=ConcurrentRegistrationTest` green 3 times in a row
- [ ] On the running app: register the spec §6 example with `curl`, then read it back

## Phase 6: Strict JSON (D-030, D-038)
**Changes**
- `src/main/resources/application.properties`:

```properties
spring.jackson.mapper.allow-coercion-of-scalars=false
spring.jackson.deserialization.accept-float-as-int=false
spring.jackson.deserialization.fail-on-unknown-properties=true
```

- `api/JacksonConfig.java`: these properties do not stop `123` becoming `"123"`, so a bean does:

```java
@Bean
JsonMapperBuilderCustomizer rejectNonStringsForTextFields() {   // org.springframework.boot.jackson.autoconfigure
    return builder -> builder.withCoercionConfig(LogicalType.Textual, config -> config
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
}
```

- `api/GlobalErrorHandler.java`: the message becomes `Request body is not valid JSON, has wrong types, or has unknown fields`.

**Tests first**
- `api/StrictJsonTest` (`@SpringBootTest`, `@AutoConfigureMockMvc`): T-28, parameterised over every case in the row, plus `""`, `1.0` and `3000000000` for a number (D-030). Each case uses a valid, unique `workflowName` and then checks that `GET` returns 404.
- `api/MalformedRequestTest`: T-03, expect the new message.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] The spec §6 example is still accepted (T-10)

## Decisions needed or made
One entry needs approval. D-031 and D-040 leave these points open, and clients can see all of them.

**Proposed D-046: Details of how definition problems are reported** (extends D-031 and D-040)
- **P-1, order within a step:** `stepId`, `priority`, `maxAttempts`, `dependencies`. For one value: required, else character then length, then duplicate. For `dependencies`: the limit first, then entries by position. Workflow level: `workflowName`, then `steps`.
- **P-2, duplicates:** `DUPLICATE_STEP_ID` is reported on the second and each later occurrence, not on the first.
- **P-3, messages:** they never repeat a client value. `field` already locates the problem. The one exception is the cycle message, which lists each step id once (design §5). Otherwise a 900 KB `stepId` repeated in 100 messages gives a 90 MB response, which is what D-040 set out to prevent. `404 WORKFLOW_NOT_FOUND` does not repeat the name from the URL either. The `409` may, because that name has passed validation.
- **P-4, dependencies on a badly named step:** if a step's id has a bad character or is too long, steps that depend on it do not also get `UNKNOWN_DEPENDENCY`. One mistake gives one problem.
- **Trade-off:** messages are less specific, so clients must read `field`.
- **In production:** no change needed. Responses stay bounded, and a UI can highlight fields from the paths.
- **Affects:** spec.md §4.1, design.md §5, test-plan.md T-14, T-20 and T-23, tradeoffs.md.
- **Recommendation:** approve. If approved, the entry and its doc updates are committed before phase 2.

Plan choices that need no decision entry, because behaviour does not change:
- `ErrorCode` values are added in the phase that first uses them.
- `WorkflowService` creates the validator itself instead of receiving a bean.

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-09 | 2 | `ArchitectureTest` |
| T-10 | 5 | `api/WorkflowApiTest` |
| T-11 | 2 | `domain/DefinitionValidatorTest` |
| T-12 | 2 | `domain/DefinitionValidatorTest` |
| T-13 | 2 | `domain/DefinitionValidatorTest` |
| T-14 | 2 (duplicate), 3 (plus a cycle) | `domain/DefinitionValidatorTest` |
| T-15 | 2 | `domain/DefinitionValidatorTest` |
| T-16 | 2 (unit), 5 (API) | `domain/DefinitionValidatorTest`, `api/WorkflowApiTest` |
| T-17 | 3 | `domain/DefinitionValidatorTest` |
| T-18 | 3 | `domain/DefinitionValidatorTest` |
| T-19 | 3 | `domain/DefinitionValidatorTest` |
| T-20 | 3 (unit), 5 (API) | `domain/DefinitionValidatorTest`, `api/WorkflowApiTest` |
| T-21 | 3 | `domain/DefinitionValidatorTest` |
| T-22 | 2 | `domain/DefinitionValidatorTest` |
| T-23 | 4 | `domain/DefinitionValidatorTest` |
| T-24 | 5 | `api/WorkflowApiTest` |
| T-25 | 5 | `api/ConcurrentRegistrationTest` |
| T-26 | 3 | `domain/DefinitionValidatorTest` |
| T-27 | 2 | `domain/DefinitionValidatorTest` |
| T-28 | 6 | `api/StrictJsonTest` |
| T-29 | 5 | `api/WorkflowApiTest` |
