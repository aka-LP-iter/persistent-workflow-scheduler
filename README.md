# Persistent Workflow Scheduler

A small backend service that stores workflow definitions (steps and the dependencies between them), starts runs, lets workers claim the steps that are ready, records each attempt's result with retries, and reports run summaries. It is a Spring Boot 4.2 HTTP service on Java 21, with in-memory storage behind repository interfaces. The exercise it answers is kept word for word in [`docs/assessment.md`](docs/assessment.md).

## Quick start
**Requirements:** JDK 21, and network access the first time (the Maven wrapper downloads Maven 3.10.2 from Maven Central). Nothing else: no Docker, no database.

If `java -version` does not show 21, point `JAVA_HOME` at a JDK 21 for the commands below. For example, with Homebrew on macOS:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
```

```bash
git clone https://github.com/aka-LP-iter/persistent-workflow-scheduler.git
cd persistent-workflow-scheduler
./mvnw test                        # build and run all tests, plus the coverage check
./mvnw spring-boot:run             # start the service on http://localhost:8080
```

Check that it is up:
```bash
curl -s localhost:8080/actuator/health
# {"groups":["liveness","readiness"],"status":"UP"}
```

Other commands:
- One test class: `./mvnw test -Dtest=RunClaimTest`
- Coverage report, written by `./mvnw test`: `target/site/jacoco/index.html`
- On Windows, use `mvnw.cmd` instead of `./mvnw`.

## API
_To be written (phase 2)._

## Walk-through
_To be written (phase 2)._

## Storage choice
_To be written (phase 3)._

## Assumptions
_To be written (phase 3)._

## Trade-offs
_To be written (phase 3)._

## Production evolution
_To be written (phase 3)._

## Known behaviour
_To be written (phase 3)._

## Tests and quality
- **805 tests**, all green. Each test-plan row has at least one test named after its ID, for example `@DisplayName("T-21 …")`, so [`docs/test-plan.md`](docs/test-plan.md) maps every rule to the test that proves it.
- **Domain logic** is tested with plain JUnit 5, no Spring context. **API tests** use MockMvc for status codes and bodies; container-level errors use a real Tomcat.
- **Acceptance:** `AcceptanceScenarioTest` sends the exercise's example bodies byte for byte and checks every response, then runs the lifecycle to the end, in both a success and a failure variant.
- **Concurrency** is tested with real threads behind a `CountDownLatch` start gate: simultaneous starts with one `requestId`, claims, completions, claims from any run, and a mixed stress test. A randomized test replays 200 seeds and checks the run's invariants after every operation.
- **Architecture:** an ArchUnit test keeps `domain` free of anything outside `java.*`, stops `api` calling `persistence`, and lets only each store's owning service use it.
- **Coverage gate:** JaCoCo fails `./mvnw test` if `domain` line coverage drops below 90 % (measured 99.72 %).
- **Performance sanity** (T-107; service level, dev Mac, measured at slice 06 close): claim and complete p99 ≤ 6 µs, summary 19 µs, a failure that blocks 999 steps 550 µs, a claim from any run over 1,000 ready runs 133 µs (503 µs with 10,000 finished runs). The target is under 50 ms.

## Project layout and docs
Base package `com.kjhaveri.scheduler`:

| Package | Holds |
|---|---|
| `domain/` | Pure logic, no Spring: definitions and their validator (with cycle detection), the `Run` aggregate and its step state transitions, the claim order, and the repository interfaces (ports) |
| `application/` | One service per platform: `WorkflowService`, `RunService`, `DispatchService`. Owns the run lock and repository calls; logs transitions and counts them |
| `persistence/` | In-memory implementations of the repository interfaces |
| `api/` | Controllers, request and response types, and `GlobalErrorHandler`, which maps every error code to an HTTP status |

| Doc | Holds |
|---|---|
| [`docs/assessment.md`](docs/assessment.md) | The original exercise. Outranks every other doc |
| [`docs/spec.md`](docs/spec.md) | Operations, API contracts, error codes, rules, non-functional requirements |
| [`docs/state-machine.md`](docs/state-machine.md) | Step and run states, transitions, invariants |
| [`docs/design.md`](docs/design.md) | Architecture, storage, concurrency, production evolution |
| [`docs/decisions.md`](docs/decisions.md) | Every decision (D-xxx), with its reasoning and status |
| [`docs/tradeoffs.md`](docs/tradeoffs.md) | For every active decision: what it gives up, and what replaces it in production |
| [`docs/test-plan.md`](docs/test-plan.md) | Every rule mapped to a test ID |
| [`docs/slices.md`](docs/slices.md), [`docs/features/`](docs/features/) | The build plan, and each slice's research, plan, progress, review and handoff |
