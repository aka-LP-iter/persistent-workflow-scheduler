# Handoff: 00-skeleton (walking skeleton)

## Built
- Spring Boot 4.2.0 on Java 21, with the Maven wrapper (`only-script`, Maven 3.10.2).
  - Starters: `spring-boot-starter-webmvc`, `spring-boot-starter-actuator`.
  - Test starters: `spring-boot-starter-webmvc-test` and ArchUnit 1.5.1.
- `SchedulerApplication` and `application.properties`, which expose only `health`.
- Endpoint: `GET /actuator/health`.
- `domain/ErrorCode`: top-level codes only. It currently holds `MALFORMED_REQUEST`, `ENDPOINT_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE` and `INTERNAL_ERROR`.
- `domain/DetailCode`: the nine spec §4.1 codes, used only inside `details` (D-028).
- `domain/ErrorDetail(DetailCode code, String message, String field)` and `domain/DomainException(ErrorCode, message[, List<ErrorDetail>])`.
- `api/ErrorResponse(code, message, details)`. `details` is omitted when empty, and a detail's `field` is omitted when null.
- `api/GlobalErrorHandler`:
  - one `ErrorCode → HttpStatus` table
  - `DomainException` → status from the table
  - unreadable JSON → `400 MALFORMED_REQUEST`
  - framework 404, 405 and 415 → standard body (D-027)
  - unexpected → `500 INTERNAL_ERROR`, with the stack trace logged only
- `application/` and `persistence/` are empty packages with `package-info.java` only.

## Tests added
All green, 17 tests:
- `ArchitectureTest`: T-01, two rules.
- `HealthEndpointTest`: T-02.
- `MalformedRequestTest`: T-03, for a syntax error and a wrong type.
- `FrameworkErrorTest`: T-04, five cases.
- `GlobalErrorHandlerTest`: supporting tests. They check that every `ErrorCode` has a status and that details are mapped and immutable.

## Deviations from plan
- Phase 4's catch-all doesn't turn every exception into a 500. Spring MVC exceptions that carry their own 4xx status are rethrown, so they keep it with Spring's default body. The human accepted this (Option A), and D-027 records it.
- Detail codes got their own enum after the review (D-028). The plan had one `ErrorCode` for both kinds.
- The T-01 ID is in the ArchUnit field names and `as(...)` text, because rule fields can't take `@DisplayName`.

## Decisions made or changed
- D-027 (new): framework-level errors use the standard error body.
- D-028 (new): detail codes are a separate `DetailCode` enum.

## Next slice must know
- **Running Maven.** JDK 21 is not on the default PATH on this Mac. Use `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`.
- **Adding an `ErrorCode`.** Add its status to `GlobalErrorHandler.STATUS_BY_CODE` in the same change. `GlobalErrorHandlerTest` fails otherwise. Slice 01 needs `INVALID_WORKFLOW_DEFINITION` (400) and `WORKFLOW_ALREADY_EXISTS` (409).
- **Validation problems.** Throw `new DomainException(ErrorCode.INVALID_WORKFLOW_DEFINITION, msg, details)` with `ErrorDetail(DetailCode.X, msg, field)`. The `DetailCode` values already exist, so don't add §4.1 codes to `ErrorCode`.
- **Spring Boot 4 package moves.** `@WebMvcTest` and `@AutoConfigureMockMvc` live in `org.springframework.boot.webmvc.test.autoconfigure`, not in the Boot 3 packages. Jackson 3 is the default, but its annotations are still `com.fasterxml.jackson.annotation.*`.
- **Name clash.** `api.ErrorResponse` clashes with `org.springframework.web.ErrorResponse`. Use the fully qualified Spring name if you need it.
- **Test-only controllers.** Nest them inside the test class. Boot's `TestTypeExcludeFilter` then keeps them out of `@SpringBootTest` contexts. ArchUnit imports production classes only.
- **Choosing the test type.** `@WebMvcTest` doesn't load Actuator. Use `@SpringBootTest` with `@AutoConfigureMockMvc` for anything that needs the full context.

## Open issues
- Slice 06: when adding the 1 MB body limit (NFR-7), make sure the rejection uses the standard body with its own code. Also check the D-027 Option A gaps: Spring 4xx errors without a code, and errors from servlet filters that reach Boot's `/error`.
- Slice 06: logging and response tidy-up.
  - Add the method and path to the `event=unexpected_error` log line.
  - Cap or drop the request path echoed in the `ENDPOINT_NOT_FOUND` message.
