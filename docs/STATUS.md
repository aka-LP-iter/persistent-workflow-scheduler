# Status: updated at close of slice 00-skeleton

Rewritten at the close of every slice. Keep it to about one page.

## Slices
| # | Slice | State | Tag |
|---|---|---|---|
| 00 | skeleton | ✅ done (PR open, tag on merge) | `slice-00` (on merge) |
| 01 | register | ⏭ next | — |
| 02 | start-run | not started | — |
| 03 | claim | not started | — |
| 04 | complete | not started | — |
| 05 | blocking-run-status | not started | — |
| 06 | hardening | not started | — |
| 07 | readme | not started | — |

## Pinned versions
- Java: 21. Homebrew `openjdk@21` 21.0.13.1, not on the default PATH. Run `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`.
- Spring Boot: 4.2.0 (`spring-boot-starter-parent`)
- Maven: 3.10.2 through the wrapper 3.3.4 (`only-script`, no jar committed)
- ArchUnit: 1.5.1 (`archunit-junit5`)
- Jackson: 3, the Boot 4 default. Annotations are still `com.fasterxml.jackson.annotation.*`.

## Codebase map
Base package `com.kjhaveri.scheduler` (`src/main/java/com/kjhaveri/scheduler/`):
- `SchedulerApplication`: Spring Boot entry point.
- `domain/`:
  - `ErrorCode`: top-level codes, each with an HTTP status.
  - `DetailCode`: spec §4.1 codes, used only in `details`.
  - `ErrorDetail` and `DomainException`.
- `api/`:
  - `ErrorResponse`: the standard error body.
  - `GlobalErrorHandler`: the single status table, plus malformed JSON, framework 404/405/415 and 500 handling.
- `application/` and `persistence/`: empty, with `package-info.java` only.
- Tests (`src/test/java/...`):
  - `ArchitectureTest` (T-01)
  - `api/HealthEndpointTest` (T-02)
  - `api/MalformedRequestTest` (T-03)
  - `api/FrameworkErrorTest` (T-04)
  - `api/GlobalErrorHandlerTest` (supporting tests)

  17 tests, all green.
- Endpoints: `GET /actuator/health` only.

## Known gaps and deferred work
- No workflow behaviour yet. Out-of-scope items are listed in spec §7.
- Slice 06:
  - body size limit (NFR-7) with a standard-body error
  - check the D-027 gaps (Spring 4xx errors without a code, filter errors reaching `/error`)
  - add request context to the `unexpected_error` log line
  - cap the path echoed in `ENDPOINT_NOT_FOUND`

  These are tracked as GitHub issues labelled `deferred`.

## Next step
After the slice 00 PR is merged and tagged, start slice 01 in a fresh Claude Code session: `/research-slice 01-register`. Read `docs/features/00-skeleton/handoff.md` first.
