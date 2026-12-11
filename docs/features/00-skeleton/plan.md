---
slice: 00-skeleton
phase: plan
based_on: docs/features/00-skeleton/research.md
git_commit: a616fd1
date: 2026-12-10
status: draft
---

# Plan: 00-skeleton (walking skeleton)

## Overview
This slice creates a buildable Spring Boot 4.2.0 project on Java 21 with the AGENTS.md package layout and the shared error model:
- `ErrorCode`, `DomainException` and `GlobalErrorHandler`, all using the standard error body
- the Actuator health endpoint
- ArchUnit guard rails

Later slices then only add behaviour. It ends with T-01 to T-03 green.

## Current state
- Only docs and `.gitignore` exist (research.md, "What already exists").
- `.gitignore:1-24` already ignores `target/`, `.mvn/wrapper/maven-wrapper.jar`, `.env*` and `.mcp.json`. It is reused unchanged.
- **JDK 21 is not installed.** Only a keg-only Homebrew `openjdk@17` exists. **Phase 1 cannot start until `java -version` shows 21 or later.**
- There is no system `mvn`. The Maven wrapper will provide Maven.

## What we're NOT doing
- Any workflow behaviour: no definitions, runs, claims, completions, repositories or services (slices.md "Not doing").
- No repository interfaces. `RunRepository` and `WorkflowDefinitionRepository` arrive in slices 01 and 02.
- No `ErrorCode` values beyond what this slice tests. Each later slice adds its own codes together with their HTTP status (YAGNI).
- No request body size limit (NFR-7 belongs to slice 06), no metrics, no structured step logging.
- No README content (slice 07).
- No framework-level error mapping (unknown path, 405, 415, 500) unless D-027 below is approved. See Phase 4.

## Approach
This follows design §1 and §6. The project is created from Spring Initializr (start.spring.io), because there is no system Maven to generate a wrapper. The Initializr zip contains a pom and a wrapper with the correct Boot 4 module names. The implementer asks the human before downloading it, then trims it to the dependencies below.

Dependencies:
- parent `spring-boot-starter-parent` 4.2.0, `java.version` 21
- `spring-boot-starter-webmvc`; the old `spring-boot-starter-web` is deprecated in 4.x
- `spring-boot-starter-actuator`
- test scope: `spring-boot-starter-webmvc-test` (brings `spring-boot-starter-test`: JUnit 5, AssertJ, MockMvc) and `com.tngtech.archunit:archunit-junit5` 1.5.1

Error model:
- `domain/ErrorCode` is a plain enum. In this slice it holds only `MALFORMED_REQUEST`.
- `domain/ErrorDetail(ErrorCode code, String message, String field)` is a record.
- `domain/DomainException extends RuntimeException` carries `ErrorCode`, a message and `List<ErrorDetail>`, an unmodifiable copy that is empty by default.
- `api/ErrorResponse(String code, String message, List<ErrorResponse.Detail> details)` is a record. `details` uses `@JsonInclude(NON_EMPTY)`, so it appears only when there are details (spec §2). Jackson 3 keeps the annotations in `com.fasterxml.jackson.annotation`.
- `api/GlobalErrorHandler` is a `@RestControllerAdvice`. It holds a single `EnumMap<ErrorCode, HttpStatus>` status table and has two handlers:
  - `DomainException` → status from the table plus the body
  - `HttpMessageNotReadableException` (invalid JSON and wrong types) → 400 `MALFORMED_REQUEST`

  Controllers never build error bodies.

The other packages:
- `application` and `persistence` get only a `package-info.java` for now, so the layout is visible.
- ArchUnit imports production classes only (`ImportOption.DoNotIncludeTests`), so the test-only controller below cannot affect the rules.

## Phase 1: Project scaffold and health endpoint
**Changes**
- `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`: from Initializr. Wrapper type `only-script`, so no jar is needed (the jar is git-ignored).
- `pom.xml`: as in Approach. No other dependencies.
- `src/main/java/com/kjhaveri/scheduler/SchedulerApplication.java`: `@SpringBootApplication` with `main`.
- `src/main/resources/application.properties`: `spring.application.name=workflow-scheduler` and `management.endpoints.web.exposure.include=health`.

**Tests first**
- `api/HealthEndpointTest`: T-02. Uses `@SpringBootTest` with `@AutoConfigureMockMvc`, because `@WebMvcTest` does not load Actuator. It runs `GET /actuator/health` and expects 200 with `$.status == "UP"`.

**Success criteria**
- [ ] `java -version` shows 21 (precondition)
- [ ] `./mvnw test` green
- [ ] `./mvnw spring-boot:run` starts, and `curl localhost:8080/actuator/health` returns `{"status":"UP"}`

## Phase 2: Error model and malformed requests
**Changes**
- `domain/ErrorCode.java`: `MALFORMED_REQUEST`.
- `domain/ErrorDetail.java`, `domain/DomainException.java`: as in Approach.
- `api/ErrorResponse.java`: as in Approach, with a static factory from `DomainException`.
- `api/GlobalErrorHandler.java`: the status table plus the two handlers. The message for malformed JSON is fixed text (`"Request body is not valid JSON or has wrong types"`). It never echoes parser internals.

**Tests first**
- `src/test/java/com/kjhaveri/scheduler/api/MalformedRequestTest`: T-03. Uses `@WebMvcTest(controllers = TestEchoController.class)` and imports `GlobalErrorHandler`.
  - `TestEchoController` is a test-only nested `@RestController` with `POST /test/echo` that accepts a record `{String name, int count}`.
  - Case "T-03 invalid JSON syntax": 400, `$.code == "MALFORMED_REQUEST"`, `$.message` present, `$.details` absent.
  - Case "T-03 wrong type": `count` sent as `"abc"` gives the same result.
- `api/GlobalErrorHandlerTest`: a plain unit test with no Spring. It checks that every `ErrorCode` has an entry in the status table, so later slices cannot add a code without a status. It also checks that a `DomainException` with details produces a body with the details in order.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Both T-03 cases pass. The body has exactly `code` and `message` keys.

## Phase 3: Architecture guard rails
**Changes**
- `src/main/java/com/kjhaveri/scheduler/application/package-info.java` and `.../persistence/package-info.java`: one-line package docs.
- No production code changes otherwise.

**Tests first**
- `ArchitectureTest`: T-01. Uses `@AnalyzeClasses(packages = "com.kjhaveri.scheduler", importOptions = DoNotIncludeTests.class)`.
  - Rule "T-01 domain depends only on java": `classes().that().resideInAPackage("..domain..").should().onlyDependOnClassesThat().resideInAnyPackage("java..", "..domain..")`.
  - Rule "T-01 api does not access persistence": `noClasses().that().resideInAPackage("..api..").should().dependOnClassesThat().resideInAPackage("..persistence..")`.
  - Before committing, the implementer checks that each rule really fires. A temporary Spring import in `domain` should make the first rule fail. Revert the import before committing.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Both rules shown to fail on a deliberate violation (not committed)

## Phase 4 (only if D-027 is approved): Framework errors in the standard body
**Changes**
- `domain/ErrorCode.java`: add `ENDPOINT_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE` and `INTERNAL_ERROR`.
- `api/GlobalErrorHandler.java`:
  - `NoResourceFoundException` → 404
  - `HttpRequestMethodNotSupportedException` → 405
  - `HttpMediaTypeNotSupportedException` → 415
  - any other `Exception` → 500 with a generic message. The stack trace is logged, never returned.

**Tests first**
- `api/FrameworkErrorTest`: T-04 (new row, added to test-plan.md at close). It runs one case per status and asserts the standard body.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Every error the service can return uses `{code, message}` (NFR-11)

## Decisions needed or made
- **Proposed D-027: Framework-level errors use the standard error body.**
  - Context: NFR-11 says *every* error uses one body shape, but spec §4.2 has no codes for an unknown path, a wrong method, a wrong content type or an unexpected server error. Without a mapping, Spring returns its own body.
  - Decision: add `ENDPOINT_NOT_FOUND` (404), `METHOD_NOT_ALLOWED` (405), `UNSUPPORTED_MEDIA_TYPE` (415) and `INTERNAL_ERROR` (500, generic message, details logged only).
  - Affects: spec §4.2, design §6, test-plan.md (new T-04 in slice 0).
  - **Recommendation: approve and do it here (Phase 4).** `GlobalErrorHandler` is being built now, and slice 06 is explicitly "no new behaviour". If it is not approved, drop Phase 4 and accept Spring's default body for these cases.
- Plan choices that need no decision entry, because they don't change the behaviour the spec defines:
  - `ErrorCode` grows per slice instead of listing all spec codes now.
  - T-03 uses a test-only controller.
  - The `webmvc` starter is used instead of the deprecated `web` starter.
  - The Spring Boot version, 4.2.0, is pinned under D-001 and recorded in STATUS.md at close.

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-01 | 3 | `ArchitectureTest` |
| T-02 | 1 | `api/HealthEndpointTest` |
| T-03 | 2 | `api/MalformedRequestTest` |
| T-04 (proposed, D-027) | 4 | `api/FrameworkErrorTest` |
