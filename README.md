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
All requests and responses are JSON. Full contracts and every error code: [`docs/spec.md`](docs/spec.md) §2 and §4.2.

| Method and path | Does | Success |
|---|---|---|
| `POST /workflows` | Register a workflow definition | `201`, the stored definition |
| `GET /workflows/{workflowName}` | Read a definition | `200` |
| `POST /workflows/{workflowName}/runs` | Start a run, idempotent by `(workflowName, requestId)` | `201` new run, `200` existing run |
| `GET /runs/{runId}` | Run summary, steps sorted by `stepId` | `200` |
| `POST /runs/{runId}/claims` | Claim up to `maxCount` runnable steps of one run | `200`, a list (maybe empty) |
| `POST /claims` | Claim up to `maxCount` runnable steps from any run | `200`, a list (maybe empty) |
| `POST /runs/{runId}/steps/{stepId}/completions` | Complete a claimed attempt with `success` or `fail` | `200`, the step's new state |
| `GET /actuator/health` | Health check | `200` |

Every error has the same body. `details` appears only when a definition is rejected, and lists every problem found (up to 100):
```json
{ "code": "STEP_NOT_IN_PROGRESS", "message": "The step is not in progress" }
```
Mostly: not found is `404`, bad input is `400`, and a conflict with current state is `409` (a name already registered, or a completion that doesn't match the current claim: wrong status, worker or attempt).

**Ids live in the URL** (D-020), so the run endpoints' bodies carry only the other fields. The exercise's example bodies, which also include `workflowName` or `runId`, still work: those endpoints ignore unknown fields, and the URL wins (D-038).

## Walk-through
The exercise's example, run against a freshly started service. Responses are shown as `#` comments.

Register the definition:
```bash
curl -s -X POST localhost:8080/workflows -H 'Content-Type: application/json' -d '{
  "workflowName": "model-publish",
  "steps": [
    { "stepId": "load-model",       "priority": 10, "maxAttempts": 1, "dependencies": [] },
    { "stepId": "validate-schema",  "priority": 9,  "maxAttempts": 2, "dependencies": ["load-model"] },
    { "stepId": "write-audit",      "priority": 5,  "maxAttempts": 1, "dependencies": ["load-model"] },
    { "stepId": "persist-metadata", "priority": 8,  "maxAttempts": 1, "dependencies": ["validate-schema"] },
    { "stepId": "publish-event",    "priority": 7,  "maxAttempts": 1, "dependencies": ["persist-metadata", "write-audit"] }
  ]
}'
# 201 Created, Location: /workflows/model-publish; the body is the stored definition
```

Start a run, then send the exercise's own body for the same `requestId`. The second call returns the same run with `200`:
```bash
curl -s -X POST localhost:8080/workflows/model-publish/runs -H 'Content-Type: application/json' \
  -d '{ "requestId": "req-1001" }'
# 201 Created, Location: /runs/run-1
# {"runId":"run-1","workflowName":"model-publish","runStatus":"running"}

curl -s -X POST localhost:8080/workflows/model-publish/runs -H 'Content-Type: application/json' \
  -d '{ "workflowName": "model-publish", "requestId": "req-1001" }'
# 200 OK
# {"runId":"run-1","workflowName":"model-publish","runStatus":"running"}
```

Claim and complete, as in the exercise:
```bash
curl -s -X POST localhost:8080/runs/run-1/claims -H 'Content-Type: application/json' \
  -d '{ "workerId": "worker-a", "maxCount": 2 }'
# [{"stepId":"load-model","attemptNumber":1}]

curl -s -X POST localhost:8080/runs/run-1/steps/load-model/completions -H 'Content-Type: application/json' \
  -d '{ "workerId": "worker-a", "attemptNumber": 1, "result": "success" }'
# {"runId":"run-1","stepId":"load-model","stepStatus":"succeeded","attemptCount":1,"runStatus":"running"}

curl -s -X POST localhost:8080/runs/run-1/claims -H 'Content-Type: application/json' \
  -d '{ "workerId": "worker-a", "maxCount": 2 }'
# [{"stepId":"validate-schema","attemptNumber":1},{"stepId":"write-audit","attemptNumber":1}]

curl -s -X POST localhost:8080/runs/run-1/steps/write-audit/completions -H 'Content-Type: application/json' \
  -d '{ "workerId": "worker-a", "attemptNumber": 1, "result": "success" }'
# {"runId":"run-1","stepId":"write-audit","stepStatus":"succeeded","attemptCount":1,"runStatus":"running"}

curl -s -X POST localhost:8080/runs/run-1/steps/validate-schema/completions -H 'Content-Type: application/json' \
  -d '{ "workerId": "worker-a", "attemptNumber": 1, "result": "fail" }'
# {"runId":"run-1","stepId":"validate-schema","stepStatus":"pending","attemptCount":1,"runStatus":"running"}

curl -s -X POST localhost:8080/runs/run-1/claims -H 'Content-Type: application/json' \
  -d '{ "workerId": "worker-b", "maxCount": 2 }'
# [{"stepId":"validate-schema","attemptNumber":2}]
```

The run summary:
```bash
curl -s localhost:8080/runs/run-1
# {"runId":"run-1","workflowName":"model-publish","runStatus":"running","steps":[
#   {"stepId":"load-model","status":"succeeded","attemptCount":1,"lastWorkerId":"worker-a"},
#   {"stepId":"persist-metadata","status":"pending","attemptCount":0,"lastWorkerId":null},
#   {"stepId":"publish-event","status":"pending","attemptCount":0,"lastWorkerId":null},
#   {"stepId":"validate-schema","status":"in_progress","attemptCount":2,"lastWorkerId":"worker-b"},
#   {"stepId":"write-audit","status":"succeeded","attemptCount":1,"lastWorkerId":"worker-a"}]}
```

A worker that serves many runs can claim from any run. Start a second run, then claim. Only `run-2` has a runnable step, so one step comes back although `maxCount` is 2:
```bash
curl -s -X POST localhost:8080/workflows/model-publish/runs -H 'Content-Type: application/json' \
  -d '{ "requestId": "req-1002" }'
# 201 Created
# {"runId":"run-2","workflowName":"model-publish","runStatus":"running"}

curl -s -X POST localhost:8080/claims -H 'Content-Type: application/json' \
  -d '{ "workerId": "worker-c", "maxCount": 2 }'
# [{"runId":"run-2","stepId":"load-model","attemptNumber":1}]
```

Completing an attempt a second time is rejected:
```bash
curl -s -X POST localhost:8080/runs/run-1/steps/load-model/completions -H 'Content-Type: application/json' \
  -d '{ "workerId": "worker-a", "attemptNumber": 1, "result": "success" }'
# 409 Conflict
# {"code":"STEP_NOT_IN_PROGRESS","message":"The step is not in progress"}
```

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
