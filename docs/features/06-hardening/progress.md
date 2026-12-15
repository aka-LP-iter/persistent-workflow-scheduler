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
  - `MaxUploadSizeExceededException`: multipart parsing is off (`spring.servlet.multipart.enabled=false`, phase 8; it was reachable before)
  - Also true now: any of these that is rethrown by `handleUnexpected` reaches `/error` through the container and gets the standard body from `ApiErrorController` (`REQUEST_REJECTED` for a 4xx), so "unreachable" is a second line of defence. MockMvc does not forward to `/error`, so only the real container shows this
- [x] Committed: `a18655c`

## Phase 8: Container rejections (D-070)
- [x] Option chosen by the human: B (2026-12-15)
- [x] Timeboxed check of the valve done; result noted below
- [x] Tests written: T-111, T-105 (real container, with and without Content-Length), T-112 (`/error` through Tomcat), plus `ContainerErrorReportValveTest` for the status mapping
- [x] Code written: `ContainerErrorReportValve`, its installer in `WebConfig`, `spring.servlet.multipart.enabled=false`
- [x] `./mvnw test` green (793 tests)
- Valve check result (2026-12-15): option B works for every case through public API, no reflection; nothing falls back to option A. The plan's premise was partly wrong: for these rejections Tomcat 11.0.27 does run the engine pipeline and reach the host (stack seen: `CoyoteAdapter.service` → `StandardEngineValve` → host valves), but Boot's `TomcatWebServerFactoryCustomizer` adds its own `ErrorReportValve` to the host from a context customizer (when `server.error.include-stacktrace=never`, the default). That inner valve wrote the HTML and committed the response before ours ran. So the valve is installed by a host `LifecycleListener` on `BEFORE_START`, after every customizer: it removes any other `ErrorReportValve`, adds ours, and names our class as the host's error valve so the host adds no other
- For D-070 at close: answered with the standard body: 400 → `REQUEST_REJECTED`, 404 → `ENDPOINT_NOT_FOUND`, 5xx → `INTERNAL_ERROR` (status 500). Left to Tomcat: any other status the container raises itself with no body (none seen in the probes). Tomcat 11 also ships a `JsonErrorReportValve`, not used because its JSON shape is not our standard body
- **Deviation, for the human to accept at review:** the walk found one reachable gap D-069 did not list. A multipart body over 1 MB got `413` with an empty body: Spring's multipart resolver (on by default) parsed it before our code ran. Fixed with `spring.servlet.multipart.enabled=false` in `application.properties`; a multipart body now gets `415 UNSUPPORTED_MEDIA_TYPE` like any non-JSON body (test in `ContainerErrorTest`, seen failing first). D-069's `MaxUploadSizeExceededException` reason becomes "multipart parsing is off". Probed too: `TRACE` already gets `405 METHOD_NOT_ALLOWED` with the standard body through `/error`
- [x] Committed: `3016903`

## Phase 9: Coverage gate (NFR-19)
- [x] JaCoCo added (version: 0.8.16, latest on Maven Central on 2026-12-15; `jacoco.version` property)
- [x] T-109: measured `domain` line coverage: 99.72 % (360 of 361 lines). Others for reference: api 97.2 %, application 100 %, persistence 100 %
- [x] Gate seen to fail with the minimum raised to 1.00: `Rule violated for package com.kjhaveri.scheduler.domain: lines covered ratio is 0.99, but expected minimum is 1.00`, BUILD FAILURE; put back to 0.90
- [x] `./mvnw test` green (791 tests, `All coverage checks have been met.`)
- Note: JaCoCo's `check` prints the figure only when the rule fails; on success the build prints "All coverage checks have been met." and the figure is in `target/site/jacoco/index.html`. The plan's "prints the domain line coverage" is met that way, not by a printed number
- Correction: the test counts given for phases 1 to 8 were summed from the Surefire report files; the phase 8 figure (793) also counted two scratch probe tests since deleted. Maven's own count after phase 9 is 791
- [x] Committed: `822fad4`

## Phase 10 (optional): Counters (D-071)
- [x] Kept (human, 2026-12-15); done last, cut first if time runs short
- [x] Decision D-071 approved (plan); entry and Affects docs deferred to `/close-slice` (see Deviations)
- [x] Tests written: T-108 (`application/RunMetricsTest` 6 tests, `api/MetricsTest` 2 tests, one of them that `/actuator/metrics` stays unexposed); seen failing first (no such constructor)
- [x] Code written: `application/RunMetrics`, `RunService` takes a `MeterRegistry` and records after `changeRun` returns in `claim`, `tryClaim` and `complete`. 12 hand-built `RunService`s in tests pass a `SimpleMeterRegistry` (the plan said 9; phases 3 and 4 added two, and one test class builds two)
- [x] `./mvnw test` green (799 tests, coverage gate met), `ConcurrentStressTest` passed 3 times
- [x] Committed: `3e5d14d`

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
- All ten phases done. Decision docs go in at close (see Deviations).
- Phase 1 done. `AcceptanceScenarioTest` has its own context key (an unused inline property), because the `model-publish` workflow it leaves in its last context would otherwise collide with `WorkflowApiTest`.

## Deviations from plan
- Phase 8: `spring.servlet.multipart.enabled=false` added to close a reachable gap (empty 413 for a large multipart body); see phase 8. Needs the human's OK and a line in D-069 at close.
- Phase 8, mechanism only: the valve is installed from a host `LifecycleListener` (`BEFORE_START`), because Boot adds its own `ErrorReportValve` after server customizers run; see phase 8.
- **Resolved (human, 2026-12-15): code now, docs at close.** Phases 5 to 10 change code and tests only; `/close-slice` adds D-067 to D-071 (text as in plan.md) and updates their Affects docs. The question was: the plan (Decisions section, and the first box of phases 5, 6, 7 and 10) adds D-067 to D-071 to `decisions.md` and updates their Affects docs (spec, design, test-plan, tradeoffs) in each phase's commit, as AGENTS.md asks ("same commit"). The `/implement-slice` command says not to change spec, state-machine, design, test-plan or decisions in this phase; they go through `/close-slice`. Earlier slices put every decision in at close. Phases 1 to 4 needed no decision, so they are unaffected.
- Phase 3, test detail only: a repeated completion in T-103 may also get `WORKER_MISMATCH` (the step was retried and claimed by another worker since), not only `STEP_NOT_IN_PROGRESS` or `ATTEMPT_MISMATCH` as the plan says. This follows from D-017's check order; the test accepts all three.

## Review fixes (human chose M-1 and S-3, 2026-12-15)
- **M-1** (client error reported as 500): Tomcat's 505 (unknown HTTP version) and 501 (unknown `Transfer-Encoding`) were answered `500 INTERNAL_ERROR`. Both now get `400 REQUEST_REJECTED`, in `ContainerErrorReportValve` and `ApiErrorController` alike, through one rule (`ApiErrorController.isCausedByClient`). Other 5xx stay `INTERNAL_ERROR`. Tests seen failing first: `ContainerErrorReportValveTest` (501, 505), `FrameworkGapTest` (forwarded 501, 505), `ContainerErrorTest.clientCausedServerStatuses` (both through real Tomcat, raw socket).
- **S-3** (method echoed): `METHOD_NOT_ALLOWED` now has the fixed message "The method is not supported for this endpoint" on both paths (`GlobalErrorHandler.METHOD_NOT_ALLOWED_MESSAGE`). Test seen failing first: `FrameworkErrorTest.wrongMethodIsNotEchoed` (method `FOO%`).
- `./mvnw test` green (805 tests, coverage gate met).
- For close: D-070 lists 501 and 505 as `REQUEST_REJECTED`, and says why (D-027's rule that a client error is never a 500); D-068 covers the method as well as the path.
- Still open from the review, not chosen for fixing now: S-1 (docs at close), S-2, N-1 to N-7.
