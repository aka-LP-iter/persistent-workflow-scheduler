---
slice: 06-hardening
phase: review
branch: slice-06-hardening
reviewed_commits: main..1ef0126 (17 commits)
date: 2026-12-15
---

# Review: 06-hardening

## Verdict
**One must-fix item** (M-1, a client error reported as a 500, added by this slice). Everything else is should-fix or nit. The design is sound, the tests are strong, and the build is green.

## Build and test result
- `./mvnw test` (Java 21): **BUILD SUCCESS**. 799 tests, 0 failures, 0 errors, 0 skipped. JaCoCo: "All coverage checks have been met."
- `./mvnw test -Dtest=ConcurrentStressTest`, run 3 times in a row: all 3 passed.
- Raw-socket probes against the running service (`./mvnw spring-boot:run`, port 18089, nothing changed). Results are under M-1 and S-3.

## What was checked
- Every T-100 to T-112 row has a test, and each one asserts the outcome, not just that no exception was thrown (table below).
- `docs/assessment.md` (D-053): nothing in the slice contradicts it. T-100 uses the exercise's request bodies byte for byte, and compares every response strictly (`AcceptanceScenarioTest.java:116-165`). The start output and both claim outputs match the assessment exactly.
- Invariants I-1 to I-11: no production `domain` class changed (`git diff --stat`). The only domain-side change is test code (`ReadinessOracle` made public, I-9 added). I-1 to I-11 are now checked after every operation of 200 random runs (T-104).
- Concurrency (D-003): `RunService` still makes every change inside `changeRun`. The counters are recorded after `changeRun` returns (`RunService.java:93`, `:107`, `:134`), outside the lock, as D-071 intends, and they don't touch run state.
- AGENTS.md design rules: no Spring in `domain`, no logic in controllers, and `api` → `application.LogValues` is an allowed dependency (the ArchUnit tests pass). The new classes each have one job.

## Test-plan coverage
| Test ID | Test | Checks the expected outcome? |
|---|---|---|
| T-100 | `api/AcceptanceScenarioTest.goldenScenario` | Yes: strict JSON, status codes and `Location` for every step |
| T-101 | `AcceptanceScenarioTest.continuationSucceeds` | Yes: every response, and the full summary sorted by `stepId` |
| T-102 | `AcceptanceScenarioTest.failureVariant` | Yes: failed and blocked statuses, run `failed`, then a claim returns `[]` |
| T-103 | `application/ConcurrentStressTest` | Yes: no duplicate claim or completion, every run finished, oracle invariants hold for each run under its lock (see N-3) |
| T-104 | `domain/RunRandomizedTest` (200 seeds, plus a test that both endings are reached) | Yes: I-1 to I-11 and ready set = scan after every operation; a rejected completion leaves `version` and the summary unchanged |
| T-105 | `api/BodySizeLimitTest`, `api/ContainerErrorTest` | Yes: 1 MB + 1 byte with and without `Content-Length`, exactly 1 MB accepted, all 5 body endpoints, nothing stored, real Tomcat (1.5 MB, with and without a length) |
| T-106 | `application/RunServiceLogTest` (2 new tests) | Yes: the fields are parsed as key-value pairs, with exactly 7 keys; LF, CR and CRLF are escaped |
| T-107 | `application/PerformanceSanityTest` | Yes: p99 < 50 ms asserted for (a), (b) and (c); (d) is recorded only, as planned |
| T-108 | `api/MetricsTest`, `application/RunMetricsTest` | Yes: before and after deltas; a rejected completion counts nothing; `/actuator/metrics` returns 404 |
| T-109 | JaCoCo `check` in `pom.xml:55-99` | Yes: the gate runs during `./mvnw test`; progress.md records seeing it fail at 1.00 |
| T-110 | `api/FrameworkErrorTest` (3 new tests) | Yes: the exact log line, escaping, the stack trace kept, and the fixed 404 message |
| T-111 | `api/ContainerErrorTest`, `api/ContainerErrorReportValveTest` | Yes, for 400 and the status mapping (see M-1 for 505) |
| T-112 | `api/FrameworkGapTest`, `ContainerErrorTest` | Yes: `/error` called directly and forwarded, each reachable Spring exception, and multipart through Tomcat |

## Must fix

### M-1: An unsupported HTTP version (a client error) is answered `500 INTERNAL_ERROR`
`ContainerErrorReportValve.java:59` maps every 5xx to `INTERNAL_ERROR`, and `:37` then overwrites the status with 500. Tomcat answers a request line like `GET /runs/x HTTP/9.9` with 505. Probed: the service now returns `HTTP/1.1 500` with `{"code":"INTERNAL_ERROR","message":"Unexpected server error"}`. Before this slice it was Tomcat's 505 page.
- This breaks D-027, which is still Active ("so a client error is never reported as a 500"), and "the 500 rule" that D-069 is to restate. It also produces a 500 with no `unexpected_error` log line, because Spring never ran.
- `ApiErrorController.java:40` has the same blanket `>= 500` rule for forwarded statuses. Through `/error` a 5xx is almost always a real server failure, so that one matters less, but the two rules should agree.
- `ContainerErrorReportValveTest.java:18` asserts the wrong mapping (`505, INTERNAL_ERROR`).
- Fix options: treat 505 (and any other 5xx that Tomcat raises for a client's request, such as 501 for an unknown transfer coding) as `REQUEST_REJECTED` 400. Or keep Tomcat's own status and only change the body. Record the choice in D-070, and add a real-container case to `ContainerErrorTest`.

## Should fix

### S-1: D-067 to D-071 are not in `decisions.md`, so the docs and the code disagree today
The human approved this ("code now, docs at close", progress.md, Deviations). Until close, though, the code contradicts Active docs:
- D-027 says errors outside Spring MVC "go to Boot's `/error` with Spring's body". `ApiErrorController` now replaces that.
- spec NFR-11 says Spring MVC errors with no code "keep their own status and Spring's body".
- spec §4.2 has no `BODY_TOO_LARGE` or `REQUEST_REJECTED` (`ApiErrorCode.java:13-14`).
- test-plan T-105 still says only "400".

`/close-slice` must add all five entries, mark D-027 `Superseded by D-069`, and update every **Affects** doc in one commit. It must also record two deviations the plan didn't have: `spring.servlet.multipart.enabled=false` (`application.properties:11`, part of D-069), and the valve being installed by a host `LifecycleListener` (`WebConfig.java:37-62`, part of D-070).

### S-2: Forwarded 4xx statuses are collapsed to 400, but the plan's D-069 says other Spring 4xx keep their status
The plan says D-069 "restates D-027's still-valid parts (… other Spring 4xx keep their status)". But `ApiErrorController.java:43` turns every forwarded 4xx other than 404, 405 and 415 into `400 REQUEST_REJECTED`, and `FrameworkGapTest.java:63-64` asserts that `413 → 400` and `431 → 400`. In MockMvc a rethrown Spring 4xx keeps its status, but through the real container it becomes 400. So the same exception gets a different status depending on the transport. Either keep the forwarded status and only use the standard body, or write the collapse into D-069 explicitly, so the decision text and the code say the same thing.

### S-3: `METHOD_NOT_ALLOWED` echoes the client's method, and the two paths give different messages
`GlobalErrorHandler.java:109` builds `"Method " + exception.getMethod() + " is not supported…"`. Probed: `FOO% /runs/x` comes back as `"Method FOO% is not supported for this endpoint"`. Tomcat accepts any token characters in the method, up to the 8 KB header limit, so this is client input echoed into a response. That is the thing D-068 removed for paths. Meanwhile `ApiErrorController.messageFor` answers the same code with the fixed `"The method is not supported for this endpoint"`. The implementer flagged this in progress.md (phase 6). Recommendation: use the fixed message in both places, under D-068.

## Nits

- **N-1** `ContainerErrorTest.java:114` checks only that the body starts with `{"code":"X","message":"`. Parse it and assert exactly two fields, as `FrameworkGapTest.expectStandardBody` does, so a broken JSON tail from the hand-built string in `ContainerErrorReportValve.java:43` would be caught.
- **N-2** The status → code mapping lives in two places with different rules: `ApiErrorController.codeFor` (`:30-44`) maps 405, 415 and other 4xx, while `ContainerErrorReportValve.codeFor` (`:52-62`) leaves 405, 408, 413, 414, 415 and 431 to Tomcat's HTML page. The probes show Tomcat answers oversized headers with 400, so no HTML page was reachable in what I tried. Still, a one-line comment saying why the two rules differ, or one shared mapping, would help a reader.
- **N-3** `ConcurrentStressTest.java:127-141`: each worker completes what it has just claimed, so "every claimed attempt completed once" (`:94`) is close to true by construction. The real safety checks are the duplicate-claim set and the invariants. That's fine, but the display name claims more than the assertion proves.
- **N-4** `RunRandomizedTest.java:47` runs all 200 seeds a second time just to count the endings. It could collect the end states from the parameterized run, or use a smaller sample. It costs about 0.3 s.
- **N-5** `MetricsTest.java:36-37` doesn't assert the start-run status before reading `$.runId`. A failed start would surface as a confusing JsonPath error.
- **N-6** `PerformanceSanityTest.java:96`: with 20 samples, case (b)'s "p99" is the maximum. Saying so in the display name or the log line would avoid confusion.
- **N-7** `ContainerErrorReportValve` is `public` (`:18`) because Tomcat instantiates it by class name (`WebConfig.java:60`). It's the only public class in `api` besides `GlobalErrorHandler`. A one-line comment would stop a later cleanup from making it package-private.

## Not checked
- Behaviour under a non-Tomcat container. D-070 accepts this coupling.
- T-107 numbers on any machine other than the one in progress.md. The thresholds are lenient by design.
