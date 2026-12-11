---
slice: 00-skeleton
phase: research
git_commit: a2f4bed
date: 2026-12-10
status: draft
---

# Research: 00-skeleton (walking skeleton)

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
The repository holds only docs and a `.gitignore`. There is no Java code, no `pom.xml` and no Maven wrapper. This slice must create a buildable Spring Boot project with the agreed package layout, the error model (`ErrorCode`, `DomainException`, `GlobalErrorHandler`, standard error body), Actuator health and ArchUnit rules, proven by T-01 to T-03. **The main risk is a blocker: JDK 21 is not installed on this Mac.** The only JDK present is a keg-only Homebrew `openjdk@17`, which is not on `PATH`. The latest stable Spring Boot is 4.2.0, a major line whose module and Jackson changes the plan has to account for.

## Relevant rules
- spec §2 (error body), NFR-11: every error uses one body `{code, message, details}`. `details` is present only for definition validation.
- spec §2.6, NFR-15: `GET /actuator/health` through Spring Actuator.
- spec §4.2: `MALFORMED_REQUEST` → 400 when the body is not valid JSON or has wrong types.
- NFR-17: `domain` has no Spring imports. Storage sits behind `RunRepository` and `WorkflowDefinitionRepository`. The interfaces are not part of this slice.
- NFR-21: `./mvnw test` and `./mvnw spring-boot:run` work on a clean machine with only JDK 21. No Docker, no external services.
- design §1: packages are `api` → `application` → `domain`, and `persistence` implements the domain ports. Dependencies point inward.
- design §6: domain and application code throw `DomainException(ErrorCode, message, details)`. `GlobalErrorHandler` (`@RestControllerAdvice`) maps `ErrorCode` → HTTP status through a single table and maps JSON parsing errors to `MALFORMED_REQUEST`. Controllers never build error responses.
- D-001: Java 21, Spring Boot, Maven wrapper. Use the latest stable Spring Boot at slice 0 and record it in STATUS.md.
- D-008: 400, 404 and 409 semantics, one body shape, and validation collects all errors into `details`.
- AGENTS.md (Package layout): base package `com.kjhaveri.scheduler`. ArchUnit enforces that `domain` depends on nothing outside `java.*` and that `api` never calls `persistence`.
- AGENTS.md (Testing): JUnit 5, AssertJ, and every test carries `@DisplayName("T-xx …")`.

## What already exists in the code
- No source code exists. `git ls-files` lists only `.gitignore` and markdown files.
- `.gitignore:1-24` already ignores `target/`, `.mvn/wrapper/maven-wrapper.jar`, IDE files, `.env*`, `.mcp.json` and `.claude/settings.local.json`. Reuse it as is. Because of the `.mvn/wrapper/maven-wrapper.jar` entry, the wrapper must work without a committed jar. The current wrapper scripts download it.
- Environment (checked 2026-12-10):
  - `java -version` fails with "Unable to locate a Java Runtime".
  - `/opt/homebrew/opt/openjdk@17` exists and reports 17.0.19.
  - Homebrew is at `/opt/homebrew/bin/brew`. There is no system `mvn`. The wrapper will supply Maven.
- Latest versions on Maven Central (checked 2026-12-10): Spring Boot `4.2.0`, ArchUnit `archunit-junit5` `1.5.1`.

## What this slice must add
- Maven wrapper (`mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`) and a `pom.xml`:
  - parent `spring-boot-starter-parent` (version pinned)
  - `java.version` 21
  - starters for web MVC, Actuator and test (JUnit 5, AssertJ)
  - `archunit-junit5` in test scope
- `com.kjhaveri.scheduler.SchedulerApplication`, the `@SpringBootApplication` entry point.
- Packages `domain`, `application`, `persistence` and `api` under `com.kjhaveri.scheduler`.
- `domain.ErrorCode`: an enum of the spec §4 codes. It holds no HTTP status, because `domain` must stay free of Spring.
- `domain.DomainException(ErrorCode, message, details)` and a value record for one detail entry `{code, message, field}`.
- `api.ErrorResponse`, a record that omits `details` when there are none.
- `api.GlobalErrorHandler` (`@RestControllerAdvice`):
  - one `ErrorCode → HttpStatus` table
  - a handler for `DomainException`
  - a handler for `HttpMessageNotReadableException` → 400 `MALFORMED_REQUEST`
- `application.properties` exposing the `health` endpoint.
- Tests: an ArchUnit test (T-01), a health API test (T-02) and a malformed-JSON API test (T-03).
- STATUS.md update with the pinned Spring Boot version. This happens at close.

## Test-plan rows in scope
- T-01 (U): ArchUnit: `domain` imports nothing outside `java.*`, and `api` does not access `persistence`. Expected: the rule passes.
- T-02 (A): `GET /actuator/health` returns 200 with status UP.
- T-03 (A): A malformed JSON body to any POST endpoint returns 400 `MALFORMED_REQUEST` with the standard error body.

## Risks and open questions
No **CONFLICT** found between the docs, or between the docs and the (empty) code.

- **BLOCKER: JDK 21 is missing.** slices.md requires `java -version` to show 21 or later before starting. Only `openjdk@17` (keg-only) is installed, and nothing is on `PATH`. The human needs to install JDK 21, for example `brew install openjdk@21` plus the `java_home` symlink, or the Temurin 21 package. Implementation cannot start until then.
- **Spring Boot 4.x (4.2.0) is the latest stable line.** Differences from Boot 3 that the plan must handle:
  - starters and test slices are split into finer modules, so `@WebMvcTest` and the MockMvc auto-configuration come from separate test modules
  - Jackson 3 is the default (`tools.jackson` packages)
  - requires Java 17+, so it is fine on 21

  The plan should confirm the exact artifact names against the 4.2.0 docs instead of copying a Boot 3 `pom.xml`.
- **T-03 has no POST endpoint to call.** This slice adds no workflow endpoints. Options are a test-only controller in `src/test` that accepts a JSON body, or deferring T-03's real-endpoint coverage to slice 01. The plan must choose one. A test-only controller keeps the row in this slice as slices.md says.
- **T-02 and slice tests.** Actuator endpoints are not loaded by `@WebMvcTest`. T-02 likely needs `@SpringBootTest` with MockMvc, or with a random port.
- **ArchUnit on empty packages.** ArchUnit fails a rule whose `that()` matches no classes by default (`archRule.failOnEmptyShould`). `domain` will hold `ErrorCode` and `DomainException`, and `api` will hold `GlobalErrorHandler`, so both rules have subjects. The rule must import only production classes (`ImportOption.DoNotIncludeTests`). Otherwise a test-only controller in `api` could trip it.
- **Errors outside `ErrorCode`.** NFR-11 says one error body shape for every error. Spring's own 404 for an unknown path, 405 and 415 currently return Spring's default body. Covering them is not required by T-01 to T-03. The plan should either handle them in `GlobalErrorHandler` or record them as out of scope for this slice.
- **Scope of `ErrorCode` in this slice.** Should it hold every spec §4.1 and §4.2 code now, or only `MALFORMED_REQUEST` (YAGNI)? The HTTP status table grows with it. This is a plan decision.
- **Wrapper jar.** The jar is git-ignored. Confirm that `./mvnw` works from a fresh clone without it (NFR-21).
