---
slice: 06-hardening
phase: plan
based_on: docs/features/06-hardening/research.md
git_commit: fac14d1
date: 2026-12-15
status: approved
---

# Plan: 06-hardening (acceptance tests and hardening)

## Overview
This slice proves the finished service. It adds the golden scenario through the API, a randomized invariant test, a multi-threaded stress test, a captured-log check and a timing check. Production changes are limited to the hardening items: the 1 MB body limit, error-handling fixes from GitHub issues #2, #3 and #5, a coverage gate (#6) and, last and optional, Micrometer counters. Each behaviour change goes through a decision entry (D-067 to D-071, proposed below).

## Current state
- All operations are built and covered by 529 green tests (STATUS.md). No T-100 to T-112 test exists.
- `api/GlobalErrorHandler.java`: `handleUnknownPath` (`:82` to `:84`) echoes the full path into the `ENDPOINT_NOT_FOUND` message; `handleUnexpected` (`:106` to `:113`) logs `event=unexpected_error` without method or path.
- `api/ApiErrorCode.java`: five HTTP-level codes. No code for an oversized body or a request the container rejects.
- No body size limit anywhere (`application.properties` only has the app name, health exposure and Jackson settings). Checked at plan time against the running service: a 2 MB `POST /workflows/x/runs` body is read in full and answered `404 WORKFLOW_NOT_FOUND`.
- `pom.xml`: no JaCoCo. `micrometer-core` comes with Actuator.
- Test scaffolding: `domain/ReadinessOracle` (package-private; I-1 to I-8, I-10, I-11; no I-9), `domain/TestWorkflows`, `application/LogCapture`, `application/RunLockHolder`, the thread pattern in `application/ConcurrentDispatchTest` (T-98), the hand-built services in `application/DispatchServiceTest`, the fresh-context setup in `api/RunIdSequenceTest`.

**Probed at plan time against the running service (`./mvnw spring-boot:run`, no code changed):**

| Request | Today |
|---|---|
| `GET /workflows/a%2Fb`, `a%2fb`, `a%5Cb`, `a%00b` | Tomcat's HTML 400 page, before Spring runs |
| `GET /` + a 10,000-character path (request line over Tomcat's 8 KB header limit) | Tomcat's HTML 400 page |
| `GET /` + a 5,000-character path | `404 ENDPOINT_NOT_FOUND`, message echoes all 5,000 characters |
| `GET /error` | `500` with Boot's body `{"timestamp":…,"status":999,"error":"None"}`: a D-027 gap the API **can** trigger |
| Empty body, bad charset, garbage `Content-Type`, `OPTIONS`, `HEAD`, trailing slash | standard body or no body, as designed |

Tomcat 11.0.27 routes its pre-Spring rejections through the engine pipeline (`CoyoteAdapter` calls `Engine.getPipeline().getFirst().invoke(...)` after `sendError`), so the HTML comes from the host's `ErrorReportValve`, and `StandardHost.setErrorReportValveClass` exists to replace it. This is the basis for D-070's recommended option.

## What we're NOT doing
- No new behaviour beyond the error-handling changes from issues #2, #3 and #5, each through a decision entry (slices.md 06 "Not doing"). The body limit (NFR-7) and the counters (NFR-16) are already in the spec; they are built, not invented.
- No optimisation from the timing test. Numbers are recorded, not tuned (handoff 05b).
- No `/actuator/metrics` endpoint. Counters are checked through the `MeterRegistry` bean (D-071).
- No change to claim, complete, readiness, turn order or the state machine. A bug found here is fixed with a regression test and noted in the handoff.
- No widening of production visibility for tests. The only visibility change is a test class (`ReadinessOracle`) becoming public.
- README (slice 07), durability, authentication: out of scope (spec §7).
- Matrix parameters (`GET /workflows/a;b` answers as for `a`, Spring strips `;b`): not changed; becomes a `deferred` GitHub issue at close (human ruling, 2026-12-15).
- Closing GitHub issues #2, #3, #5, #6 happens at `/close-slice`.

## Approach
Tests only for phases 1 to 4. The randomized test lives in `domain`, next to `ReadinessOracle`. The stress, log and timing tests are plain JUnit in `application`, building `WorkflowService`, `RunService` and `DispatchService` by hand on the in-memory repositories (the `DispatchServiceTest` pattern); `ReadinessOracle` becomes a public test class so `application` tests can call it (it still reaches `Run`'s package-private hooks from inside `domain`). The golden scenario is a `@SpringBootTest` MockMvc test with a fresh context per method, so run ids start at `run-1`.

Production changes stay in `api`, except the counters (D-071), which sit in `application` next to the change they count:
- `api/RequestBodyLimit` (`@ControllerAdvice` implementing `RequestBodyAdvice`): rejects a body over 1 MB before Jackson reads it (D-067).
- `GlobalErrorHandler`: fixed `ENDPOINT_NOT_FOUND` message, method and path in `unexpected_error` (D-068), a handler for the body-limit exception.
- `api/ApiErrorController` (Boot `ErrorController`): replaces Boot's `BasicErrorController`, so `/error` and anything forwarded to it gets the standard body (D-069).
- `api/ContainerErrorReportValve` and a `WebServerFactoryCustomizer` in `api/WebConfig`: the container's own rejections get the standard body (D-070, recommended option).
- `application/RunMetrics`: the five design §7 counters, fed by `RunService` (D-071).
Design §6 (error handling), §7 (observability) and §5 (the oracle) are the references.

## Phase 1: Golden scenario through the API
**Changes**
- None in `src/main`.

**Tests first**
- `api/AcceptanceScenarioTest` (`@SpringBootTest`, `@AutoConfigureMockMvc`, `@DirtiesContext(BEFORE_EACH_TEST_METHOD)`):
  - T-100: register `model-publish` (spec §6 table), then steps 1 to 7 with the assessment's request bodies byte for byte (claim and completion bodies keep their `runId` and `stepId`, D-038). Assert the exact JSON of every response (`json(..., JsonCompareMode.STRICT)`), status codes and the `Location` header of the start.
  - T-101: steps 1 to 7, then 8 to 11. Assert each claim and completion body, then the summary: `runStatus: succeeded`, all five steps `succeeded`, sorted by `stepId`, attempt counts 1 except `validate-schema` 2.
  - T-102: steps 1 to 7, then at step 8 `fail`. Assert the completion response, then the summary: `validate-schema` `failed` (2 attempts), `persist-metadata` and `publish-event` `blocked` (0 attempts), run `failed`; a further claim returns `[]`.
- Shared steps 1 to 7 go in one private helper so T-101 and T-102 do not repeat them.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] The request bodies in T-100 are copied from `docs/assessment.md` unchanged

## Phase 2: Randomized invariant test
**Changes**
- `src/test/.../domain/ReadinessOracle.java`: class and the two static methods become `public` (test code). Add I-9 to `assertInvariants`, or to a new `assertSnapshotUnchanged(run, definition, initialStepIds)`: the summary's step ids equal the definition's step ids (sorted), and `runId`, `requestId`, `workflowName` are unchanged. The snapshot itself is an immutable record built only by the validator (D-042), so the step set is what can drift. Update its Javadoc ("I-1 to I-11").

**Tests first**
- `domain/RunRandomizedTest` (plain JUnit 5, `@ParameterizedTest` over 200 fixed seeds):
  - T-104: each seed builds a random valid DAG through `TestWorkflows` (2 to 40 steps; each step depends on a random subset of earlier steps, so it is acyclic; priorities 0 to 5, with ties; `maxAttempts` 1 to 3). Then it loops until the run is not `running`: pick at random a claim (`maxCount` 1 to 4, one of three workers), a valid completion of an `in_progress` step (`success` or `fail`), or an invalid completion (wrong worker, wrong attempt, step not in progress), which must throw and leave `run.version()` and the summary unchanged. After **every** operation: `ReadinessOracle.assertInvariants` (I-1 to I-8, I-10, I-11, ready set equals the full scan) and the I-9 check. A step budget (for example 10,000 operations) fails the seed if the run never finishes.
  - The failing seed is in the display name so a failure can be replayed.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] At least one seed ends `succeeded` and at least one ends `failed` with blocked steps (asserted over the whole set, so the generator is known to reach both)

## Phase 3: Stress test and captured logs
**Changes**
- None in `src/main`.

**Tests first**
- `application/ConcurrentStressTest`:
  - T-103: build the services by hand. Register three workflows (a chain, a diamond with `maxAttempts` 3, and a wide fan-out of 50 steps), start 30 runs across them. 8 worker threads behind a `CountDownLatch` start gate, each with its own seeded `Random`, loop until every run is finished or a 30 s deadline: claim from any run (`DispatchService.claim`), or claim within a random run (`RunService.claim`), then complete what it claimed with a random result; sometimes complete an attempt it already completed, which must fail with `STEP_NOT_IN_PROGRESS` or `ATTEMPT_MISMATCH`.
  - Records: every claimed `(runId, stepId, attemptNumber)` goes into a concurrent set (a duplicate add fails the test); every accepted completion likewise. After the threads join: no duplicate claims, no duplicate completions, every claimed attempt completed once, every run `succeeded` or `failed`, and `ReadinessOracle.assertInvariants` holds for each run, read from the repository. Safety only, no turn-order checks (D-065).
- `application/RunServiceLogTest` (extend):
  - T-106: one claim and one completion through `RunService` with `LogCapture`: exactly one `step_transition` line each, each with all six fields (`runId`, `stepId`, `workerId`, `attemptNumber`, `from`, `to`) parsed as key-value pairs. Then the same with `workerId` `"w\nevent=step_transition"` (and a CR): still one line per transition, with the line break escaped.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `./mvnw test -Dtest=ConcurrentStressTest` passes 3 times in a row

## Phase 4: Timing sanity check
**Changes**
- None in `src/main`.

**Tests first**
- `application/PerformanceSanityTest` (plain JUnit, hand-built services, `RunService`'s logger raised to `WARN` for the test and restored after, so logging does not dominate):
  - T-107 (a): a 1,000-step wide workflow (no dependencies). 200 warm-up operations, then 1,000 timed `claim(maxCount 1)`, 1,000 timed `complete(success)`, 1,000 timed `getSummary`.
  - T-107 (b): a fan-out of 1 root and 999 dependents. 20 runs; time `complete(fail)` of the root, which blocks 999 steps (the T5 cascade worst case).
  - T-107 (c): 1,000 ready runs of a 10-step workflow; time 1,000 `DispatchService.claim(maxCount 1)`.
  - T-107 (d), recorded only: the same as (c) with 10,000 finished runs added (handoff 05b). Not asserted.
  - Each case asserts p99 under 50 ms (NFR-9). Measured at the service level, without HTTP, so 50 ms is a lenient bound for microsecond operations. All p50 and p99 numbers are logged once, and copied into `progress.md` and the handoff.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Numbers for (a) to (d) recorded in `progress.md`

## Phase 5: Request body limit (D-067)
**Changes**
- `api/ApiErrorCode.java`: add `BODY_TOO_LARGE`.
- `api/GlobalErrorHandler.java`: table entry `BODY_TOO_LARGE → 400`; handler for `RequestBodyTooLargeException` → `{code: BODY_TOO_LARGE, message: "Request body is larger than 1 MB"}`.
- `api/RequestBodyLimit.java` (new, `@ControllerAdvice`, `RequestBodyAdvice`), `api/RequestBodyTooLargeException.java` (new, unchecked, package-private):
  ```java
  static final int MAX_BODY_BYTES = 1_048_576; // 1 MB (NFR-7, D-039)
  public HttpInputMessage beforeBodyRead(HttpInputMessage input, ...) throws IOException {
      if (input.getHeaders().getContentLength() > MAX_BODY_BYTES) throw new RequestBodyTooLargeException();
      byte[] body = input.getBody().readNBytes(MAX_BODY_BYTES + 1);  // covers chunked bodies with no Content-Length
      if (body.length > MAX_BODY_BYTES) throw new RequestBodyTooLargeException();
      return new BufferedInput(input.getHeaders(), body);           // the bytes Jackson then reads
  }
  ```
  The exception is unchecked, so Spring's argument resolver (which wraps only `IOException`) lets it reach `GlobalErrorHandler` unchanged. Applies to every `@RequestBody` in our controllers; Actuator is not affected.

**Tests first**
- `api/BodySizeLimitTest` (MockMvc):
  - T-105: a `POST /workflows` body of 1 MB + 1 byte with `Content-Length` → `400 BODY_TOO_LARGE`, standard body; the same without `Content-Length` (MockMvc request built from a stream) → same; a body of exactly 1 MB (valid JSON padded with spaces) → not `BODY_TOO_LARGE`; one oversized body on each of the four other `@RequestBody` endpoints → `BODY_TOO_LARGE`; nothing stored (a following `GET /workflows/{name}` → 404).
- `GlobalErrorHandlerTest`: the table-completeness test already covers the new code.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] T-105's expected result in test-plan.md reads `400 BODY_TOO_LARGE, standard body` (D-067 Affects)

## Phase 6: Error message and log context (D-068)
**Changes**
- `api/GlobalErrorHandler.java`:
  - `handleUnknownPath`: fixed message `"No endpoint for this method and path"`. No client value is echoed (same rule as D-046 for definition messages).
  - `handleUnexpected(Exception, HttpServletRequest)`: `log.error("event=unexpected_error method={} path={}", method, escape(requestUri), exception)`.
- Escaping is shared with `TransitionLog`: move its escape function to a new public `application/LogValues.escape(String)` and call it from both. `api` → `application` is an allowed dependency.

**Tests first**
- `api/FrameworkErrorTest` (extend, it already has the test-only throwing controller):
  - T-110 (a): an unexpected exception → `500 INTERNAL_ERROR` and one `event=unexpected_error` line with `method=GET` and the path; a request URI holding a raw line break comes out escaped (only MockMvc can send one, Tomcat rejects it, so this guards the log against a future container or proxy). The log is captured with a `ListAppender` on `GlobalErrorHandler`'s logger.
  - T-110 (b): `GET` of a 5,000-character unknown path → `404 ENDPOINT_NOT_FOUND`, message equals the fixed text.
- `application/TransitionLogTest`: unchanged tests still pass after the move.
- Update any existing test that expects the old `"No endpoint for GET /…"` message.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `grep` shows no other place that writes a client path into a response

## Phase 7: The `/error` path and the D-027 gaps (D-069)
**Changes**
- `api/ApiErrorCode.java`: add `REQUEST_REJECTED` (400, "The server rejected the request before it reached the API"). Table entry in `GlobalErrorHandler`.
- `api/ApiErrorController.java` (new, implements Boot's `ErrorController`, mapped to `/error`; Boot then drops `BasicErrorController`, which is `@ConditionalOnMissingBean(ErrorController.class)`). Reads `jakarta.servlet.error.status_code`:
  - none (a client called `/error` directly) or 404 → `404 ENDPOINT_NOT_FOUND`
  - 405 → `METHOD_NOT_ALLOWED`, 415 → `UNSUPPORTED_MEDIA_TYPE`
  - 5xx → `500 INTERNAL_ERROR`
  - any other 4xx → `400 REQUEST_REJECTED`
  Uses the same `ErrorResponse` and status table as `GlobalErrorHandler` (a package-private `statusFor`), so the table stays single.
- No other change unless the walk below finds a reachable gap.

**Tests first**
- `api/FrameworkGapTest` (MockMvc, `@SpringBootTest`):
  - T-112 (a): `GET /error`, `POST /error` → standard body, `404 ENDPOINT_NOT_FOUND`.
  - T-112 (b): each case from Spring's `ResponseEntityExceptionHandler` list that our endpoints can raise gets one test asserting the standard body. Expected reachable today and already mapped: `HttpRequestMethodNotSupportedException`, `HttpMediaTypeNotSupportedException`, `HttpMessageNotReadableException`, `NoResourceFoundException`. The rest (`HttpMediaTypeNotAcceptableException` given D-047, `MissingPathVariableException`, `MissingServletRequestParameterException`, `MissingServletRequestPartException`, `ServletRequestBindingException`, `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `NoHandlerFoundException`, `AsyncRequestTimeoutException`, `ConversionNotSupportedException`, `TypeMismatchException`, `HttpMessageNotWritableException`, `MaxUploadSizeExceededException`, `ErrorResponseException`) are listed in D-069 with the reason each cannot happen (string path variables, no query parameters, no `@Valid`, no async, no multipart, Accept ignored).
  - `ApiErrorController` unit cases for each status branch (forwarded request with the status attribute set).

**Success criteria**
- [ ] `./mvnw test` green
- [ ] D-069's unreachable list matches the code (a reviewer can check each reason in one look)

## Phase 8: Container rejections (D-070)
**Changes (option B, approved; see D-070)**
- `api/ContainerErrorReportValve.java` (new): extends Tomcat's `ErrorReportValve`; for a response with an error status and no body yet, writes `application/json` with the standard body: 400 → `REQUEST_REJECTED`, 404 → `ENDPOINT_NOT_FOUND`, 5xx → `INTERNAL_ERROR`; any other status is left to Tomcat (listed in D-070).
- `api/WebConfig.java`: a `WebServerFactoryCustomizer<TomcatServletWebServerFactory>` that installs it on the host (`StandardHost.setErrorReportValveClass`, through a context customizer, or by replacing the valve in the host pipeline, whichever Boot 4.2 allows without reflection).
- **First step of the phase, timeboxed:** write T-111 against the real container and see which rejections the valve reaches. Any case it can't reach is recorded under option A in D-070 and asserted as recorded. If the valve can't be installed through public API at all, stop and report before falling back to option A for everything.

**Tests first**
- `api/ContainerErrorTest` (`@SpringBootTest(webEnvironment = RANDOM_PORT)`, JDK `HttpClient`, which sends `%2F` unchanged):
  - T-111: `GET /workflows/a%2Fb`, `/workflows/a%5Cb` → `400 REQUEST_REJECTED`, `application/json`, standard body (or, per case, the recorded option-A behaviour).
  - Also here, because they need the real container: a request line over 8 KB → `400 REQUEST_REJECTED`; T-105 once through Tomcat with a 1.5 MB body (under Tomcat's 2 MB `max-swallow-size`, so the response is read reliably) → `400 BODY_TOO_LARGE`; T-112 (a) `GET /error` through Tomcat.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] No response from the real container is HTML for the cases above

## Phase 9: Coverage gate (NFR-19)
**Changes**
- `pom.xml`: `jacoco-maven-plugin` (latest 0.8.x that supports Java 21, pinned): `prepare-agent`; `report` and `check` bound to the `test` phase after Surefire, so `./mvnw test` runs them. Rule: element `PACKAGE`, include `com.kjhaveri.scheduler.domain`, `LINE` `COVEREDRATIO` minimum `0.90`. JaCoCo is downloaded on first build (Maven Central is already assumed, NFR-21).
- If `domain` is under 90%, add the missing unit tests (named after the rows they belong to) rather than lowering the bar.

**Tests first**
- T-109: the gate itself. Check it once by hand: raise the minimum to `1.00` locally, see `./mvnw test` fail with the coverage message, put it back. Note the measured figure and this check in `progress.md`.

**Success criteria**
- [ ] `./mvnw test` green and prints the `domain` line coverage
- [ ] The gate was seen to fail when set above the measured value
- [ ] STATUS.md (at close) records the JaCoCo version

## Phase 10 (optional, cut first): Counters (D-071)
**Changes**
- `application/RunMetrics.java` (new, package-private): holds `scheduler.claims`, `scheduler.completions` (tag `result` = `success` or `fail`), `scheduler.retries` (T3), `scheduler.steps.failed` (T4), `scheduler.steps.blocked` (one per blocked step), built from a `MeterRegistry`.
- `application/RunService.java`: takes a `MeterRegistry`; after `changeRun` returns in `claim`, `tryClaim` and `complete`, records the result (steps claimed, completion outcome). A rejected change records nothing. Claims from any run go through `tryClaim`, so `DispatchService` needs no change (D-056).
- The 9 tests that build `RunService` by hand pass a `SimpleMeterRegistry`.

**Tests first**
- `application/RunMetricsTest` (plain JUnit, `SimpleMeterRegistry`): a claim of 2 → `claims` +2; a retryable fail → `completions{fail}` +1, `retries` +1; a final fail that blocks 2 → `steps.failed` +1, `steps.blocked` +2; a rejected completion → no change.
- `api/MetricsTest` (`@SpringBootTest`, MockMvc):
  - T-108: a claim and a completion through the API → `scheduler.claims` and `scheduler.completions{result=success}` increased, read from the `MeterRegistry` bean.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `ConcurrentStressTest` still passes 3 times

## Decisions needed or made
All reviewed by the human on 2026-12-15; every recommendation was accepted (answers below). None is in `decisions.md` yet: each entry is added, with its **Affects** docs and `tradeoffs.md`, in the commit of the phase that builds it (see progress.md).

- **D-067: The 1 MB body limit is checked while Spring MVC reads the body, with its own code.** A `RequestBodyAdvice` reads at most 1 MB + 1 byte (or rejects on `Content-Length` first) and throws before Jackson parses. Exactly 1,048,576 bytes is allowed. `400 BODY_TOO_LARGE` with the standard body; 400 rather than HTTP's 413 because D-039 and NFR-7 fix 400. *Why not a servlet filter:* a filter error goes to `/error`, outside `GlobalErrorHandler` (D-027). *Trade-off:* a body over Tomcat's 2 MB `max-swallow-size` may see the connection closed before the client reads the 400. *In production:* the gateway or load balancer enforces the size first. *Affects:* spec §4.2 and NFR-7, design §6, test-plan T-105, tradeoffs.md. **Approved as written** (400, new code `BODY_TOO_LARGE`; not 413, not `MALFORMED_REQUEST`).
- **D-068: `ENDPOINT_NOT_FOUND` has a fixed message, and `unexpected_error` logs the method and escaped path.** No client value in the message (as D-046 for definition messages); the log keeps the detail. Escaping shared with `TransitionLog` via `application/LogValues`. *Alternative:* cap the echoed path at, say, 200 characters, which keeps the hint but still reflects client input. *Affects:* spec §4.2, design §6 and §7, test-plan T-110, tradeoffs.md. **Approved: fixed message.**
- **D-069: `/error` answers with the standard body; supersedes D-027.** D-027's second exception ("errors raised outside Spring MVC … go to Boot's `/error` with Spring's body") stops being true, and the probe shows `GET /error` is reachable today, so D-027's "the current API can't trigger either case" is wrong. The new entry restates D-027's still-valid parts (the four codes, the 500 rule, other Spring 4xx keep their status), adds `REQUEST_REJECTED` (400) and `ApiErrorController`, and lists every Spring MVC exception judged unreachable with its reason. *Affects:* spec §4.2 and NFR-11, design §6, test-plan T-04 and T-112, slices.md (00 tests, by reference), tradeoffs.md. **Approved: supersedes D-027** (not an extension), so D-027's status becomes `Superseded by D-069`.
- **D-070: Requests the container rejects before Spring runs** (encoded `/`, `\` or NUL in the path; request line or headers over 8 KB). Two options. **Approved: option B.**
  - **B (recommended):** replace the host's `ErrorReportValve` with one that writes the standard body (`REQUEST_REJECTED` for 400). Meets NFR-11's "one body shape for every error". Costs one Tomcat-specific class, a coupling to a container internal that a Jetty switch would need to redo. Any case the valve cannot reach is recorded as under A.
  - **A:** keep Tomcat's HTML 400 and record it as an exception in D-027's terms; T-111 asserts the recorded 400. No code. Justified because names can't hold `/`, `\` or control characters (D-037), so no stored workflow is unreachable.
  - *In production:* a gateway normalises or rejects such URLs with its own body either way. *Affects:* spec §4.2 and NFR-11, design §6, test-plan T-111, tradeoffs.md.
- **D-071 (only if phase 10 is kept): Counters are recorded by `RunService` after a change is applied, and are not exposed over HTTP.** Counted outside the run lock (counters are thread-safe and need no order). `scheduler.claims` counts steps, not requests. `/actuator/metrics` stays unexposed; only health is (NFR-15), so the HTTP surface does not grow. *In production:* expose through a Prometheus registry behind the management port. *Affects:* spec NFR-16, design §7, test-plan T-108, tradeoffs.md. **Approved: phase 10 is kept, done last, cut first if time runs short.**
- No decision is needed for the test-only choices (seeds, thread counts, timing method, JaCoCo binding); they are recorded here and in the handoff.

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-100 | 1 | `api/AcceptanceScenarioTest` |
| T-101 | 1 | `api/AcceptanceScenarioTest` |
| T-102 | 1 | `api/AcceptanceScenarioTest` |
| T-103 | 3 | `application/ConcurrentStressTest` |
| T-104 | 2 | `domain/RunRandomizedTest` (with `ReadinessOracle`, I-9 added) |
| T-105 | 5, 8 | `api/BodySizeLimitTest`; `api/ContainerErrorTest` (real container) |
| T-106 | 3 | `application/RunServiceLogTest` |
| T-107 | 4 | `application/PerformanceSanityTest` |
| T-108 | 10 (optional) | `api/MetricsTest`, `application/RunMetricsTest` |
| T-109 | 9 | JaCoCo `check` in `pom.xml` (the gate is the test) |
| T-110 | 6 | `api/FrameworkErrorTest` |
| T-111 | 8 | `api/ContainerErrorTest` |
| T-112 | 7, 8 | `api/FrameworkGapTest`; `api/ContainerErrorTest` (`/error` through Tomcat) |

## Resolved questions (human, 2026-12-15)
- Labels: T-106 and T-107 keep the **U** label. They run in `application` as plain JUnit with no Spring context; no test-plan change.
- T-107 measures at the service level, not over HTTP.
- `GET /workflows/a;b` answers as for workflow `a` (Spring strips matrix parameters). Out of scope: listed under "Open issues" in the handoff and opened as a `deferred` GitHub issue at close.

## Still open
- Whether Boot 4.2 lets the error valve be installed without reflection is checked at the start of phase 8 (see the stop rule there).
