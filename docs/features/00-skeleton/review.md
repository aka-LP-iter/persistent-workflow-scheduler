---
slice: 00-skeleton
phase: review
git_commit: 1315c7f
date: 2026-12-10
status: done
---

# Review: 00-skeleton (walking skeleton)

## Scope reviewed
- `git log --oneline main..HEAD`: 9 commits, from `a616fd1` (research) to `1315c7f` (deviation accepted).
- `git diff main...HEAD`:
  - the Maven wrapper, `pom.xml` and `.gitattributes`
  - 8 production files under `src/main`
  - 5 test classes
  - the slice docs
- Checked against:
  - slices.md 00-skeleton
  - spec §2 (error body), §2.6, §4.2, NFR-11, NFR-17, NFR-21
  - design §1 and §6
  - D-001 and D-008
  - D-027, approved in plan.md but not yet in decisions.md
  - test-plan T-01 to T-03
  - AGENTS.md design and testing rules

## Test run
`./mvnw clean test` (JDK 21.0.13.1): **17 tests, 0 failures, 0 errors, BUILD SUCCESS.**
- `ArchitectureTest`: 2
- `HealthEndpointTest`: 1
- `MalformedRequestTest`: 2
- `GlobalErrorHandlerTest`: 7, of which 5 are parameterised over `ErrorCode`
- `FrameworkErrorTest`: 5

There are no concurrency tests in this slice, so no triple run was needed.

## Test-plan coverage
| Row | Test | Checks the real outcome? |
|---|---|---|
| T-01 | `ArchitectureTest.java:18-22`, `:25-29` | Yes. Both rules were shown to fail on a deliberate violation (progress.md, Phase 3). |
| T-02 | `HealthEndpointTest.java:22-28` | Yes. It checks 200 and `$.status == "UP"`. |
| T-03 | `MalformedRequestTest.java:27-51` | Yes. It checks 400, `code`, the exact `message`, that `details` is absent, and that the body has exactly 2 keys, for both a syntax error and a wrong type. |
| T-04 (D-027, row to be added at close) | `FrameworkErrorTest.java:32-69` | Yes. It checks the status, the code and a 2-key body for 404, 405 (plus the `Allow` header), 415 and 500 (no leaked message). |

## Out of scope for this slice
- Run invariants I-1 to I-9, state transitions and the per-run lock (D-003) don't apply yet. This slice has no `Run`, no repositories and no services, so there is nothing that could break them.

## Findings

### Must fix
**None.**

### Should fix
1. **Detail codes and top-level codes share `ErrorCode`, and a test forces every code to have an HTTP status.**
   - Where: `GlobalErrorHandlerTest.java:21-26` requires a status for every `ErrorCode`. `ErrorDetail.java:10` types the detail code as `ErrorCode`.
   - In slice 01 the spec §4.1 detail codes (`EMPTY_STEPS`, `DUPLICATE_STEP_ID`, `DEPENDENCY_CYCLE` and others) only ever appear inside `details`. The top-level code is `INVALID_WORKFLOW_DEFINITION` (spec §2.1).
   - With the current design, slice 01 must either give each of those detail codes a meaningless HTTP status, or weaken the test.
   - Options:
     - (a) a separate `ValidationProblem` / detail-code enum for §4.1
     - (b) map the detail codes to 400 on purpose and say so in a comment
   - Recommendation: decide before or in slice 01's plan. Either way it is fine to merge slice 00 as it is. List it under "Open issues" for slice 01.
2. **Test IDs are attached to tests that don't test that row.**
   - Where: `GlobalErrorHandlerTest.java:23`, `:29` and `:47` are labelled "T-03", but they test the status table, the mapping of details and the immutability of `DomainException`, not malformed JSON.
   - Why it matters: AGENTS.md wants test names to read as specifications and to map to test-plan rows. A reader looking for T-03 will find unrelated tests.
   - Suggested fix: drop the ID from these three display names, because they are supporting tests not tied to a row. Or add a test-plan row for them at close.

### Nit
1. **`ErrorResponse` has the same simple name as Spring's `org.springframework.web.ErrorResponse`.**
   - Because of this, `GlobalErrorHandler.java:89` must spell out the fully qualified Spring type. The Javadoc `{@link ErrorResponse}` at `GlobalErrorHandler.java:21` only resolves to ours because of the package.
   - A name such as `ErrorBody` would remove the ambiguity. The glossary has no term for it, and spec §2 calls it the "error body".
2. **The 404 message echoes the request path.**
   - Where: `GlobalErrorHandler.java:64` (`"No endpoint for GET /nope"`).
   - It is harmless in JSON, but it returns client input unbounded.
   - A fixed message, or a capped path length, would be tidier. Revisit with the size limits in slice 06.
3. **`DomainException` accepts a null message.**
   - Where: `DomainException.java:19-23`.
   - A null message would produce `"message": null`, which spec §2 doesn't foresee. `ErrorDetail` already rejects a null message (`ErrorDetail.java:14`).
   - A `requireNonNull(message)` would make the two consistent.
4. **The unexpected-error log line has no request context.**
   - Where: `GlobalErrorHandler.java:92`.
   - Adding the method and path to `event=unexpected_error` would help when debugging. This fits slice 06's logging check.
5. **Option A's residual gap should be visible in the docs.** This is the accepted deviation, progress.md "Deviations".
   - Spring exceptions that carry their own status keep Spring's body. `FrameworkErrorTest.java:64-69` asserts only the status.
   - Errors raised outside MVC, for example in a servlet filter, also go to Boot's `/error` with Spring's body.
   - Make sure D-027's final text at close names both, so NFR-11 isn't over-claimed.
6. **Test controllers rely on Spring Boot's `TestTypeExcludeFilter`.**
   - Where: `MalformedRequestTest.java:53` and `FrameworkErrorTest.java:78`.
   - Both define `POST /test/echo`. They don't collide in `HealthEndpointTest`'s full context only because Boot excludes classes nested in test classes from component scanning.
   - Fine as it is, but a one-line comment would save a future reader the puzzle.

## AGENTS.md design rules
- **No Spring in `domain`:** `domain` imports only `java.util` (`DomainException.java:3-4`, `ErrorDetail.java:3`). ArchUnit enforces this.
- **No logic in controllers:** there are no production controllers. Error bodies are built only in `GlobalErrorHandler`, as design §6 requires.
- **One error-code-to-status table:** `GlobalErrorHandler.java:31-42`. `ErrorCode` holds no HTTP status (`ErrorCode.java:3-6`).
- **YAGNI:** no extra interfaces or factories. `application/` and `persistence/` hold only `package-info.java`, as planned.
- **Records and immutable collections:** `ErrorResponse` and `ErrorDetail` are records, and every list is copied with `List.copyOf` (`ErrorResponse.java:19`, `DomainException.java:22`).
- **Running on a clean machine (NFR-21):** the wrapper is `only-script` (`maven-wrapper.properties:2`), so it works without the git-ignored jar. No Docker or external services are needed.

## Verdict
**No must-fix items.** The slice is ready for `/close-slice` once the human decides on should-fix 1 and 2. Those can also be deferred, with should-fix 1 recorded as an open issue for slice 01. Items to carry into close:
- the D-027 entry, with the Option A wording from nit 5
- spec §4.2, design §6 and the test-plan T-04 row
- pinning Spring Boot 4.2.0 in STATUS.md

## Resolution (2026-12-10)
- Should-fix 1: **fixed.** The human chose a separate enum. `domain/DetailCode` holds the §4.1 codes, `ErrorDetail` uses it, and `ErrorCode` is top-level only.
- Should-fix 2: **fixed.** The test-ID prefixes were removed from `GlobalErrorHandlerTest`.
- Nits: not addressed. Carry nit 5 (Option A wording) into D-027 at close.
- `./mvnw clean test` after the fixes: 17 tests, all green.
