# Progress: 06-hardening (acceptance tests and hardening)

Updated by the implement session after every step, so a new session can resume.

## Phase 1: Golden scenario through the API
- [x] Tests written: T-100, T-101, T-102 (pass on the existing code, as expected for acceptance tests)
- [x] Code written (none expected, none written)
- [x] `./mvnw test` green (532 tests)
- [x] Committed: `4363262`

## Phase 2: Randomized invariant test
- [x] `ReadinessOracle` public, I-9 added (`assertSnapshotUnchanged`)
- [x] Tests written: T-104 (200 seeds plus one test that both endings are reached). Checked by mutation: dropping the retry's ready-set add fails 181 seeds on I-10
- [x] `./mvnw test` green (733 tests)
- [x] Committed: `f29adfd`

## Phase 3: Stress test and captured logs
- [x] Tests written: T-103, T-106
- [x] Code written (none expected, none written)
- [x] `./mvnw test` green (736 tests)
- [x] `ConcurrentStressTest` passed 3 times (about 0.15 s each)
- [x] Committed: `3965b9c`

## Phase 4: Timing sanity check
- [x] Tests written: T-107
- [x] Numbers recorded below
- [x] `./mvnw test` green (740 tests)
- [x] Committed: `34b8d6a`

## Phase 5: Request body limit (D-067)
- [x] Decision D-067 approved (plan); entry and Affects docs deferred to `/close-slice` (see Deviations)
- [x] Tests written: T-105 (MockMvc); seen failing first (201, 404 and 200 instead of 400)
- [x] Code written: `RequestBodyLimit`, `RequestBodyTooLargeException`, `BODY_TOO_LARGE` in `ApiErrorCode` and the table
- [x] `./mvnw test` green (748 tests)
- For close: T-105's expected result in test-plan.md becomes `400 BODY_TOO_LARGE, standard body` (D-067 Affects)
- [x] Committed: `3ce00f4`

## Phase 6: Error message and log context (D-068)
- [x] Decision D-068 approved (plan); entry and Affects docs deferred to `/close-slice` (see Deviations)
- [x] Tests written: T-110 (three tests in `FrameworkErrorTest`, seen failing first: echoed path, no method or path in the log)
- [x] Code written: fixed `ENDPOINT_NOT_FOUND` message, `unexpected_error method=… path=…`, escaping moved to public `application/LogValues`
- [x] `./mvnw test` green (751 tests). No existing test expected the old message
- [x] `grep` for request paths in `src/main`: only the escaped log line
- For review: `METHOD_NOT_ALLOWED`'s message still names the request's method ("Method X is not supported…"). Tomcat only accepts token characters there, and it is outside D-068 (paths), so left as is
- [x] Committed: `a925ccd`

## Phase 7: The `/error` path and the D-027 gaps (D-069)
- [x] Decision D-069 approved (supersedes D-027, plan); entry and Affects docs deferred to `/close-slice` (see Deviations)
- [x] Tests written: T-112 (`FrameworkGapTest`, 14 tests; the `/error` cases seen failing first with Boot's 500 body)
- [x] Code written: `ApiErrorController` (replaces `BasicErrorController`), `REQUEST_REJECTED` (400) in `ApiErrorCode` and the table; fixed messages shared through constants in `GlobalErrorHandler`
- [x] `./mvnw test` green (766 tests)
- For close, D-069's unreachable list, each reason checked by `grep` over `src/main` (2026-12-15):
  - `HttpMediaTypeNotAcceptableException`: Accept is ignored, JSON always (D-047)
  - `MissingPathVariableException`: every `@PathVariable` is in its mapping's pattern
  - `TypeMismatchException`, `ConversionNotSupportedException`: every path variable is a `String`; no other bound parameter
  - `MissingServletRequestParameterException`, `MissingServletRequestPartException`, `ServletRequestBindingException`: no `@RequestParam`, `@RequestPart`, `@RequestHeader`, `@CookieValue` or `@MatrixVariable`
  - `MethodArgumentNotValidException`, `HandlerMethodValidationException`: no `@Valid`, `@Validated` or constraint annotations
  - `NoHandlerFoundException`: Spring raises `NoResourceFoundException` instead (mapped)
  - `AsyncRequestTimeoutException`: no async handlers
  - `HttpMessageNotWritableException`: responses are records of strings and numbers
  - `ErrorResponseException` (and `ResponseStatusException`): never thrown by our code
  - `MaxUploadSizeExceededException`: checked against the real container in phase 8 (see there)
  - Also true now: any of these that is rethrown by `handleUnexpected` reaches `/error` through the container and gets the standard body from `ApiErrorController` (`REQUEST_REJECTED` for a 4xx), so "unreachable" is a second line of defence. MockMvc does not forward to `/error`, so only the real container shows this
- [ ] Committed: `<hash>`

## Phase 8: Container rejections (D-070)
- [x] Option chosen by the human: B (2026-12-15)
- [ ] Timeboxed check of the valve done; result noted below
- [ ] Tests written: T-111, T-105 (real container), T-112 (`/error` through Tomcat)
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 9: Coverage gate (NFR-19)
- [ ] JaCoCo added (version: ___)
- [ ] T-109: measured `domain` line coverage: ___ %
- [ ] Gate seen to fail with the minimum raised above the measured value
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 10 (optional): Counters (D-071)
- [x] Kept (human, 2026-12-15); done last, cut first if time runs short
- [x] Decision D-071 approved (plan); entry and Affects docs deferred to `/close-slice` (see Deviations)
- [ ] Tests written: T-108
- [ ] Code written
- [ ] `./mvnw test` green, `ConcurrentStressTest` passed 3 times
- [ ] Committed: `<hash>`

## Timing numbers (T-107)
| Case | p50 | p99 |
|---|---|---|
| (a) claim, 1,000-step workflow | 0 µs | 1 µs |
| (a) complete | 0 µs | 6 µs |
| (a) summary | 14 µs | 19 µs |
| (b) final fail blocking 999 steps | 447 µs | 550 µs |
| (c) claim from any run, 1,000 ready runs | 84 µs | 133 µs |
| (d) as (c) plus 10,000 finished runs (recorded only) | 331 µs | 503 µs |

Service level, no HTTP, full `./mvnw test` run on the dev Mac (Java 21), 2026-12-15. A run of the class alone gave numbers of the same order (for example (a) summary p99 59 µs, (c) p99 207 µs). (d) is about 3 to 4 times (c): every claim from any run lists the finished runs too (D-063); recorded, not tuned.

## Notes for a resuming session
- Run tests with `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`.
- Phases 1 to 4 done. Decision docs go in at close (see Deviations).
- Phase 1 done. `AcceptanceScenarioTest` has its own context key (an unused inline property), because the `model-publish` workflow it leaves in its last context would otherwise collide with `WorkflowApiTest`.

## Deviations from plan
- **Resolved (human, 2026-12-15): code now, docs at close.** Phases 5 to 10 change code and tests only; `/close-slice` adds D-067 to D-071 (text as in plan.md) and updates their Affects docs. The question was: the plan (Decisions section, and the first box of phases 5, 6, 7 and 10) adds D-067 to D-071 to `decisions.md` and updates their Affects docs (spec, design, test-plan, tradeoffs) in each phase's commit, as AGENTS.md asks ("same commit"). The `/implement-slice` command says not to change spec, state-machine, design, test-plan or decisions in this phase; they go through `/close-slice`. Earlier slices put every decision in at close. Phases 1 to 4 needed no decision, so they are unaffected.
- Phase 3, test detail only: a repeated completion in T-103 may also get `WORKER_MISMATCH` (the step was retried and claimed by another worker since), not only `STEP_NOT_IN_PROGRESS` or `ATTEMPT_MISMATCH` as the plan says. This follows from D-017's check order; the test accepts all three.
