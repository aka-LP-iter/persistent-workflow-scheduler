---
slice: 06-hardening
phase: research
git_commit: befd7bb
date: 2026-12-15
status: draft
---

# Research: 06-hardening (acceptance tests and hardening)

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
All five required operations and `POST /claims` are built and covered by 529 green tests (slice 05b handoff). This slice adds no behaviour: it adds the golden acceptance scenario through the API (T-100 to T-102), a multi-threaded stress test and a randomized invariant test (T-103, T-104), the 1 MB body limit (T-105, NFR-7), a captured-log check (T-106), a timing sanity check (T-107, NFR-9) and optional Micrometer counters (T-108, NFR-16). Most of the test scaffolding already exists: `ReadinessOracle` (built for T-104), `LogCapture`, `RunLockHolder`, and the thread patterns in `ConcurrentDispatchTest`. The only production code expected is the body size limit and, if kept, the metrics. The main risks are (1) the body limit, which no part of the stack enforces today and which must give the standard error body even though D-027 says a servlet-filter error gets Spring's body, and (2) the four deferred GitHub issues, now in scope by human ruling (T-109 to T-112), whose error-handling changes each need a decision entry.

## Relevant rules
- assessment, "Example Interaction": the exact request and response bodies T-100 must reproduce, including `runId: "run-1"`.
- spec §6: the golden scenario, its continuation (8 to 11) and the failure variant.
- spec §2.8, R-8, D-058, D-064 to D-066: claim from any run; used by T-103 and T-107.
- spec NFR-1, NFR-2, NFR-4: claim and complete atomic per run, runs never block each other, proven by multi-threaded tests (T-103).
- spec NFR-3: idempotent start under concurrency (already T-35; not repeated here).
- spec NFR-5, NFR-6: step, dependency and id limits (already enforced, slice 01; no new work).
- spec NFR-7, D-039: request body up to 1 MB; exceeding it returns 400 (T-105). Spec §4.2 has no error code for it.
- spec NFR-8: validation O(steps + dependencies) (built in slice 01; T-107 does not time it).
- spec NFR-9: claim, complete and summary p99 < 50 ms on a 1,000-step workflow, and a claim from any run with 1,000 ready runs (T-107).
- spec NFR-10: no durability (README, slice 07).
- spec NFR-11, D-027: one error body shape for every coded error; errors raised outside Spring MVC (servlet filters) go to Boot's `/error` with Spring's body.
- spec NFR-12, NFR-13: status codes and deterministic responses (T-100 checks exact outputs).
- spec NFR-14, D-045, D-061, D-062: one `step_transition` line per state change with all six fields, written under the run lock in apply order; control characters escaped (T-106).
- spec NFR-15: health endpoint (exists, T-02).
- spec NFR-16, design §7: optional counters `scheduler.claims`, `scheduler.completions{result}`, `scheduler.retries`, `scheduler.steps.failed`, `scheduler.steps.blocked` (T-108).
- spec NFR-22, NFR-23, D-065, D-066: fairness only holds between claims that do not overlap; a concurrent test must check safety only (handoff 05b).
- state-machine §4 I-1 to I-11: must hold after every operation (T-104), and at the end of the stress run (T-103).
- state-machine §5, D-003: every change is all-or-nothing under the run lock.
- design §5: the full scan stays in the tests as an oracle; the ready set must always equal it (T-104, D-054).
- D-056: Dispatch → Run → Workflow; new dispatch behaviour (for example metrics) goes in `DispatchService`, never in `RunService`. Only `RunService` uses `RunRepository` (T-54 ArchUnit rule).
- slices.md 06: "Not doing: new behaviour. Bugs found here are fixed with a regression test and noted in the handoff."

## What already exists in the code
Main code (`src/main/java/com/kjhaveri/scheduler/`):
- `application/RunService.java:42` `startRun`, `:53` `getSummary`, `:64` `runsWithRunnableSteps`, `:80` `claim`, `:98` `tryClaim`, `:115` `complete`. All changes go through `changeRun` (`:153`), which saves and logs under the lock (`:157` to `:160`, `log.info("{}", line)`). Reused as is; the natural home for completion, retry, failure and blocked counters if T-108 is kept (the `CompletionOutcome` at `:123` carries `stepStatus` and `blockedStepIds`).
- `application/TransitionLog.java:18` builds the `step_transition` line; `:30` escapes `\`, CR, LF and other control characters. Reused by T-106 unchanged.
- `application/DispatchService.java:44` `claim(workerId, maxCount)`: lists ready runs once (`:48`), passes of one step per run (`:50` to `:65`). Reused by T-103 and T-107. Under D-056 a dispatch-level counter would go here.
- `api/GlobalErrorHandler.java:33` the single code → status table; `:76` maps `HttpMessageNotReadableException` to `MALFORMED_REQUEST`; `:82` to `:84` `handleUnknownPath` echoes the full request path into the message (GitHub issue #3); `:106` to `:113` `handleUnexpected` rethrows Spring `ErrorResponse` exceptions and logs `event=unexpected_error` with no method or path (issue #3).
- `api/ApiErrorCode` holds the HTTP-level codes (`MALFORMED_REQUEST`, `ENDPOINT_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `INTERNAL_ERROR`). A body-too-large code, if added, belongs here (D-041) and in the table at `GlobalErrorHandler.java:49` to `:53`.
- `src/main/resources/application.properties`: only the app name, health exposure and strict Jackson settings. **No request body size limit is configured anywhere** (no filter, no property, no converter limit).
- `pom.xml`: Spring Boot 4.2.0 parent, `spring-boot-starter-webmvc`, `spring-boot-starter-actuator` (brings `micrometer-core`, so NFR-16 needs no new dependency), test deps `spring-boot-starter-webmvc-test` and ArchUnit 1.5.1. No JaCoCo plugin (NFR-19, issue #6); JaCoCo is not in the local Maven repository, so adding it downloads it on first build.
- `domain/Run.java:77` `claim`, `:99` `complete`, `:145` `hasRunnableSteps`, `:170` `status`, `:182` `summary`, `:208` the "ready but depends on a failed step" assertion (D-054). Package-private test hooks: `readyStepIds()`, `unmetDependencies(stepId)` (`:223`), `stepState(stepId)` (`:228`). These hooks are only visible to tests in package `domain`.

Test code (`src/test/java/com/kjhaveri/scheduler/`):
- `domain/ReadinessOracle.java:22` `runnableStepIds` (the full scan) and `:35` `assertInvariants` covering I-1 to I-8, I-10, I-11. Its Javadoc (`:14`) says it is for T-104. **It does not check I-9** (step set and definition snapshot never change), which T-104 lists. It is package-private and uses package-private `Run` hooks, so it can be used only from package `domain`.
- `domain/TestWorkflows.java:13` `step`, `:17` `stepWithAttempts`, `:21` `workflow` build definitions through the validator.
- `application/LogCapture.java:16` attaches a Logback `ListAppender` to `RunService`'s logger; reusable for T-106.
- `application/RunServiceLogTest.java:61` T-76 already checks one line per transition for a claim and a completion, in apply order and under the lock; T-106 overlaps it and adds the all-fields and line-break checks end to end.
- `application/TransitionLogTest.java:35` already checks that a `workerId` with LF, CR and BEL stays one line (unit level). Its comment at `:9` says the captured-log test T-106 is in slice 06.
- `application/ConcurrentDispatchTest.java:102` T-98: threads mixing claims from any run, per-run claims and completions with a `CountDownLatch` start gate and per-thread seeded `Random` (`:114` to `:122`). The closest pattern for T-103. `:195` `ListingHookRunService` is the test seam for "between listed and claimed".
- `application/DispatchServiceTest.java:31` builds `RunService` and `DispatchService` by hand on in-memory repositories (no Spring); T-97 there is the seeded-random single-thread pattern.
- `application/RunLockHolder.java` holds a run lock on another thread.
- `api/RunIdSequenceTest.java:21` to `:23` `@SpringBootTest`, `@AutoConfigureMockMvc`, `@DirtiesContext(BEFORE_EACH_TEST_METHOD)` so run ids start at `run-1`. T-100 needs the same, because it expects `run-1`.
- `api/FrameworkErrorTest.java:25` `@WebMvcTest` with a test-only controller for T-04; the 500 and "other 4xx keep their status" cases are there.
- `api/WorkflowApiTest.java` already registers `model-publish` (T-10), but no test runs the §6 scenario. No T-100 to T-108 test exists (`grep` finds only the two comments above).

## What this slice must add
- `api` E2E test class (MockMvc, `@SpringBootTest`, fresh context per test): T-100 (steps 1 to 7 with the exercise's bodies unchanged, including `runId` and `stepId` in the completion body), T-101 (8 to 11), T-102 (failure variant).
- Stress test (real threads, `CountDownLatch` gate): several runs, many workers mixing `RunService.claim`, `DispatchService.claim` and `complete` with random results (T-103). Safety checks only (no turn-order assertions, D-065).
- Randomized invariant test in package `domain`: random valid DAGs, random claims and results, `ReadinessOracle.assertInvariants` after every operation, plus an I-9 check (T-104).
- Request body limit of 1 MB returning 400 with the standard error body (T-105, NFR-7, issue #2). Production code plus, very likely, a new error code and a decision entry (see risks).
- Captured-log test: one claim and one completion through `RunService`, each line has `runId`, `stepId`, `workerId`, `attemptNumber`, `from`, `to`; a `workerId` with a line break stays one line (T-106).
- Timing test: 1,000-step workflow, timings of claim, complete and summary; claim from any run with 1,000 ready runs; p99 under a lenient threshold (T-107). Handoff 05b also asks to time `POST /claims` with many finished runs and record the number, not optimise it.
- Optional: Micrometer counters named in design §7 and an API test that they increase (T-108, NFR-16).
- JaCoCo with a 90% line check on `domain` that runs in `./mvnw test` (T-109, NFR-19, issue #6).
- Method and path (escaped) in the `unexpected_error` log line, and a capped path, or a fixed message, in `ENDPOINT_NOT_FOUND` (T-110, issue #3). Changes `GlobalErrorHandler.java:83` and `:111`.
- The standard body for `%2F` / `%5C` in a URL, or a decision recording the exception (T-111, issue #5).
- Re-check of the D-027 gaps against the finished API (T-112, issue #2).

## Test-plan rows in scope
- T-100 (E): spec §6 steps 1–7 exactly as written, with the exercise's request bodies unchanged (D-038) → exact outputs.
- T-101 (E): spec §6 continuation 8–11 → run `succeeded`.
- T-102 (E): spec §6 failure variant → validate-schema `failed`, persist-metadata and publish-event `blocked`, run `failed`.
- T-103 (C): stress, several runs, many worker threads claiming (within one run and from any run) and completing at random → every attempt completed at most once; invariants hold at the end; all runs reach a terminal status.
- T-104 (U): randomized DAGs and results, invariants I-1 to I-11 after every operation, ready set equals the full scan (D-054).
- T-105 (A): body over 1 MB → 400.
- T-106 (U): captured logs for one claim and one completion; a `workerId` with a line break → one `step_transition` line each with all fields (NFR-14); still one line (D-045).
- T-107 (U): 1,000-step workflow claim, complete, summary timings; a claim from any run with 1,000 ready runs → p99 under 50 ms (NFR-9), lenient threshold.
- T-108 (A, optional): metrics after a claim and a completion → counters increased (NFR-16).
- T-109 (U): line coverage of `domain` measured during `./mvnw test` → at least 90%, build fails below (NFR-19, issue #6).
- T-110 (A): unexpected exception; very long unknown path → `unexpected_error` line has method and path, escaped; `ENDPOINT_NOT_FOUND` message never echoes more than a fixed length (issue #3).
- T-111 (A): `%2F` and `%5C` in a URL through the real container → standard body, or the recorded exception (issue #5).
- T-112 (A): every Spring MVC exception the API can raise without an `ErrorCode` → standard body, or listed as unreachable in a decision (NFR-11, D-027, issue #2).

## Risks and open questions
- **Scope (resolved by the human, 2026-12-15).** Research found a conflict: `docs/slices.md` did not list work that STATUS.md and GitHub issues #2, #3, #5 and #6 assign to slice 06. The human ruled that all four are in this slice. `docs/slices.md` (06 entry: delivers, read list, tests T-100 to T-112, and an exception to "no new behaviour" for the error-handling changes, each through a decision entry) and `docs/test-plan.md` (new rows T-109 to T-112) were updated in the same commit as this note. The plan must add the decision entries those changes need.
- **T-111 can't use MockMvc.** Tomcat rejects `%2F` and `%5C` before Spring runs, and MockMvc has no Tomcat, so the test needs `@SpringBootTest(webEnvironment = RANDOM_PORT)` with a real HTTP client. Whether the standard body can be returned at all depends on where Tomcat rejects the request (connector-level rejections bypass Spring's error page); the plan must check this before choosing between a fix and a recorded exception.
- **T-112 is partly a review.** It needs a list of the Spring MVC exceptions the finished API can raise (for example a missing body, or `HttpMediaTypeNotAcceptableException` given D-047). The plan should make that list from the code and test each reachable one.
- **T-105 vs issue #2.** T-105 expects only "400"; issue #2 asks for the standard body with its own code. The plan's decision entry for the body limit should also tighten T-105's expected result.
- **Body limit vs D-027 and NFR-11.** Nothing limits the body today. D-027 records that an error raised in a servlet filter reaches Boot's `/error` with Spring's body, not the standard one, so the obvious filter-based limit would break NFR-11 and issue #2's request for "the standard `{code, message}` body with its own code". The limit has to be enforced where `GlobalErrorHandler` sees it (for example when the body is read inside Spring MVC), or the filter has to write the standard body itself. The plan must pick one and say how it handles a chunked body with no `Content-Length`.
- **No error code exists for an oversized body.** Spec §4.2 has none, T-105 only says "400", and issue #2 asks for its own code. A new `ApiErrorCode` (for example `BODY_TOO_LARGE`) is a behaviour addition that needs a decision entry updating spec §4.2, NFR-7, design §6, test-plan T-105 and tradeoffs.md. Using `MALFORMED_REQUEST` would avoid a new code but its message would be wrong. Also: HTTP's own status for this is 413, but D-039 and NFR-7 fix 400; keep 400 unless a decision changes it.
- **I-9 is not in `ReadinessOracle`.** T-104 lists I-1 to I-11, but `assertInvariants` covers I-1 to I-8, I-10, I-11. T-104 must add an I-9 check (step ids and the definition snapshot unchanged after each operation).
- **Where T-103 checks invariants.** `ReadinessOracle` and the `Run` hooks it uses are package-private in `domain`, but the stress test drives `RunService` and `DispatchService` in `application`. Options: check I-1 to I-8 from `RunSummary` plus the definition in `application` (I-10 and I-11 need the hooks), or make the oracle work from the summary only. The plan must choose; widening production visibility only for tests should be avoided.
- **"Every attempt completed at most once" (T-103).** The test must record every `(runId, stepId, attemptNumber)` claimed and every successful completion, and check no attempt is claimed twice or completed twice. Completions racing a re-claim must get `409` rather than succeed.
- **Level labels.** T-106 and T-107 are marked **U** (domain unit test, no Spring), but log lines are written in `application` and T-107 includes a claim from any run, which is `DispatchService`. They can still be plain JUnit tests without Spring (like `RunServiceLogTest` and `DispatchServiceTest`), just in `application`. Not a behaviour conflict; noted so the plan places them deliberately.
- **T-100 needs `run-1`.** The exact output includes `runId: "run-1"`, so the E2E class needs a fresh context per test (`@DirtiesContext(BEFORE_EACH_TEST_METHOD)`, as in `RunIdSequenceTest` and `DispatchApiTest`), or the run id counter will have moved.
- **T-100 request bodies "unchanged".** The exercise's claim and completion bodies carry `runId` (and the completion `stepId`) in the body; the endpoints take them from the URL and ignore the body copies (D-038). The test must send the bodies exactly as in the assessment.
- **Timing tests are flaky by nature.** T-107 says "lenient threshold"; the plan should fix the threshold, the number of samples, a warm-up, and how the numbers are recorded (handoff 05b asks to record the many-finished-runs number, not optimise it). Keep it out of the concurrency tests' "run 3 times" rule or include it there explicitly.
- **Metrics and D-056.** If T-108 is kept: step counters (completions, retries, failures, blocked) belong in `RunService` (they come from `CompletionOutcome`), and a "claims from any run" counter, if any, in `DispatchService`. Counting under the run lock vs after it is a choice to record. A `MeterRegistry` dependency in `application` is a Spring/Micrometer import there, which is allowed (only `domain` must be Spring-free).
- **JaCoCo needs a download** (not in `~/.m2`). NFR-21 says `./mvnw test` works on a clean machine with only JDK 21; Maven Central access is already assumed for the other dependencies, so this is fine, but the plan should check the coverage gate does not break `./mvnw test` if it is added.
- Minor doc staleness (not behaviour conflicts): issue #2 cites D-021, which D-039 superseded; STATUS.md's slice table still says 05b "PR open, tag on merge", but PR #15 is merged and tag `slice-05b` exists. Close-slice should refresh STATUS.md.
- **Java.** Tests need `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test` on this Mac (STATUS.md).
