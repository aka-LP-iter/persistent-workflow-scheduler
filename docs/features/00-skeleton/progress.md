# Progress: 00-skeleton (walking skeleton)

Updated by the implement session after every step, so a new session can resume.

## Phase 1: Project scaffold and health endpoint
- [x] Precondition: `java -version` shows 21 (Homebrew openjdk@21 21.0.13.1, used via `JAVA_HOME=/opt/homebrew/opt/openjdk@21`)
- [x] Tests written: T-02 (failed first: no `@SpringBootConfiguration`)
- [x] Code written
- [x] `./mvnw test` green (1 test). `spring-boot:run` serves `{"status":"UP"}` on /actuator/health
- [x] Committed: `6ebd52d`

## Phase 2: Error model and malformed requests
- [x] Tests written: T-03 (plus the `GlobalErrorHandlerTest` status-table check). Failed first: missing classes
- [x] Code written
- [x] `./mvnw test` green (6 tests)
- [x] Committed: `b78816d`

## Phase 3: Architecture guard rails
- [x] Tests written: T-01 (ID in rule field names and `as(...)`: ArchUnit fields cannot take `@DisplayName`)
- [x] Each rule checked against a deliberate violation (not committed): both reported `Rule 'T-01 ...' was violated`
- [x] `./mvnw test` green (8 tests)
- [x] Committed: `a19d705`

## Phase 4: Framework errors in the standard body (D-027, approved 2026-12-10)
- [x] Tests written: T-04 (failed first: Spring's default bodies, and the 500 escaped unhandled)
- [x] Code written
- [x] `./mvnw test` green (17 tests). Running app checked: 404 and 405 return `{code, message}`
- [x] Committed: `f2a1022`

## Notes for a resuming session
- JDK 21 is not on the default PATH. Run Maven with `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw ...`.
- Wrapper scripts and `.gitattributes` come from Spring Initializr (Boot 4.2.0, wrapper 3.3.4, `only-script`, Maven 3.10.2). `pom.xml` was hand-written.

## Deviations from plan
- **Phase 4 catch-all is narrower than "any other `Exception` → 500".** If the plan were followed literally, Spring MVC's own client errors that have no D-027 code would come back as 500. One example is a missing request parameter, which should be a 400. The handler rethrows any `org.springframework.web.ErrorResponse` exception so Spring keeps its 4xx status. Those errors therefore still use Spring's default body. The test "T-04 other framework 4xx errors keep their status" pins this down. No behaviour the spec defines changes. **The human accepted this on 2026-12-10 (Option A).** At `/close-slice`: (1) D-027's text says Spring exceptions that carry their own 4xx status keep it, and the standard body covers every code in the status table; (2) add an Open issue for slice 06 to check this when it adds the body size limit (NFR-7).
- **T-01 naming.** ArchUnit rule fields cannot take JUnit `@DisplayName`, so the ID is in the field name (`T01_...`) and in the rule's `as("T-01 ...")` text. AGENTS.md allows "a comment or display name".
- **Extra 405/415 detail.** The 405 response carries the `Allow` header, and the 415 response carries `Accept`, both taken from Spring's exception headers.
- **Review fixes (after `/review-slice`, human chose "Fix both now").**
  - Should-fix 1: the human chose a separate enum. A new `domain/DetailCode` holds the spec §4.1 detail codes, and `ErrorDetail.code` is now a `DetailCode`. `ErrorCode` keeps only top-level codes, and each has an HTTP status. The nine §4.1 constants are declared now so the type has real values. The validation that uses them stays in slice 01. At close, add a line to design §6 (a new type, no behaviour change).
  - Should-fix 2: removed the "T-03" prefix from the three supporting tests in `GlobalErrorHandlerTest`. They don't test a test-plan row.
