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
- [x] Committed: see `slice-00: phase 3` in git log

## Phase 4: Framework errors in the standard body (D-027, approved 2026-12-10)
- [ ] Tests written: T-04
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Notes for a resuming session
- JDK 21 is not on the default PATH. Run Maven with `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw ...`.
- Wrapper scripts and `.gitattributes` come from Spring Initializr (Boot 4.2.0, wrapper 3.3.4, `only-script`, Maven 3.10.2). `pom.xml` was hand-written.

## Deviations from plan
- None.
