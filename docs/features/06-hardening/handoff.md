# Handoff: 06-hardening (acceptance tests and hardening)

Written at close. The next slice reads this instead of earlier research and plans.

## Built
No new endpoint and no `domain` production change. Error handling, limits and counters:
- `api/RequestBodyLimit` (`RequestBodyAdvice`), `RequestBodyTooLargeException`: a body over 1,048,576 bytes is `400 BODY_TOO_LARGE`, checked on `Content-Length` or while reading, before Jackson (D-067).
- `api/ApiErrorController`: replaces Boot's `BasicErrorController`; `/error` answers with the standard body by forwarded status (D-069).
- `api/ContainerErrorReportValve`: replaces Tomcat's HTML page for requests rejected before Spring runs; installed by a host `LifecycleListener` in `WebConfig` (D-070). 501 and 505 are `400 REQUEST_REJECTED`, never a 500.
- `ApiErrorCode`: new `BODY_TOO_LARGE`, `REQUEST_REJECTED`. `GlobalErrorHandler`: fixed messages for 404 and 405, shared as constants; `unexpected_error method=… path=…` (D-068).
- `application/LogValues` (escaping, shared with `TransitionLog`); `application/RunMetrics` (five counters, recorded by `RunService` after `changeRun`, D-071).
- `application.properties`: `spring.servlet.multipart.enabled=false`. `pom.xml`: JaCoCo 0.8.16, `domain` line coverage ≥ 90 % fails the build otherwise (measured 99.72 %).

## Tests added
805 tests, all green; `ConcurrentStressTest` green 3 runs in a row.
- `AcceptanceScenarioTest`: T-100 to T-102 (the exercise's bodies byte for byte, strict JSON)
- `ConcurrentStressTest`: T-103 · `RunRandomizedTest`: T-104 (200 seeds, I-1 to I-11; `ReadinessOracle` now public, I-9 added)
- `BodySizeLimitTest`, `ContainerErrorTest`: T-105 · `RunServiceLogTest`: T-106 · `PerformanceSanityTest`: T-107 · `MetricsTest`, `RunMetricsTest`: T-108
- JaCoCo `check`: T-109 · `FrameworkErrorTest`: T-110 · `ContainerErrorTest`, `ContainerErrorReportValveTest`: T-111 · `FrameworkGapTest`, `ContainerErrorTest`: T-112
- T-107 numbers (service level, dev Mac): claim/complete p99 ≤ 6 µs, summary 19 µs, a fail blocking 999 steps 550 µs, a claim from any run over 1,000 ready runs 133 µs, the same with 10,000 finished runs 503 µs.

## Deviations from plan
- Multipart parsing turned off (an empty `413` was reachable for a large multipart body); recorded in D-069.
- The valve is installed from a host `LifecycleListener`, not a server customizer: Boot adds its own valve afterwards. Recorded in D-070.
- Decision entries and their Affects docs went in at close, not per phase (human, 2026-12-15).
- Review fixes M-1 (501/505 were 500) and S-3 (method echoed). S-2 (forwarded 4xx collapsed to 400) resolved by writing the rule into D-069; no code change.

## Decisions made or changed
- New and active: D-067, D-068, D-069, D-070, D-071. Superseded: D-027 (by D-069).

## Next slice must know
- **The README has real material now:** T-107's numbers above, the coverage figure, D-067 to D-071 in `tradeoffs.md`, and the "Beyond the exercise" table. Build the README from `tradeoffs.md`, not from the decision log.
- **Error codes for the README's API section:** spec §4.2 now has `BODY_TOO_LARGE` and `REQUEST_REJECTED`. Every error, including Tomcat's own rejections, has the `{code, message}` body; messages never echo the path or method.
- **Run commands still need Java 21 on the path:** `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`. The README's commands must work from a fresh clone; say the JDK requirement plainly.
- **`/actuator/metrics` is deliberately not exposed** (D-071); don't document it as an endpoint. Health is the only Actuator endpoint.
- **Traps if code changes later:** a new `@RequestParam`, `@RequestHeader` or `@Valid` makes one of D-069's "unreachable" exceptions reachable; re-check that list. MockMvc does not forward to `/error` and never runs the valve, so container behaviour needs `ContainerErrorTest`'s real-server style. `AcceptanceScenarioTest` has its own context key because its workflow would collide with `WorkflowApiTest`'s.
- **The README must state** the claim order ruling from slice 05b (the assessment's rule is per run; `POST /claims` orders runs by turns).

## Open issues
- `GET /workflows/a;b` answers as for workflow `a`: Spring strips matrix parameters. Names can't contain `;` (D-037), so nothing stored is hidden, but the request is not rejected. Slice 07 states it in the README as known behaviour; a fix needs its own decision.
- Review should-fix and nits not fixed (N-1 to N-7) are listed on the pull request.
