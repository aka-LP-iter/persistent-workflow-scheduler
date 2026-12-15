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
**In memory** (D-002), behind two repository interfaces in `domain`: `WorkflowDefinitionRepository` and `RunRepository`. The in-memory implementations in `persistence` are the only storage code, so a database adapter replaces them without touching the domain, the services or the API. The store owns the run lock: `RunRepository.read` and `update` run the caller's work while holding it, which a database does with a transaction. A run is saved as plain values with `Run.snapshot()` and rebuilt with `Run.restore`, which rejects any state the rules could not have produced. A test-only store that keeps nothing but snapshots runs the service unchanged (D-072). State is lost on restart, and only one instance can run at a time.

**How claims and updates stay safe with many workers today.** A run is one aggregate with one lock (D-003), held by the store (D-072). Every change is load → apply a domain method → save, inside that lock, so a claim or completion is atomic for its run: no step is claimed twice and no update is lost. Runs never share a lock, so workers on different runs never wait for each other. Starting a run is idempotent even under simultaneous duplicate requests, through an atomic put-if-absent on the `(workflowName, requestId)` key. Claiming from any run uses `tryLock` and skips a busy run instead of waiting (D-058). Multi-threaded tests prove each of these.

**With several instances** the per-process lock is no longer enough, so state and coordination move to PostgreSQL behind the same interfaces: the run lock becomes a row lock (`SELECT … FOR UPDATE` on the run), the idempotency key a unique constraint, run ids a sequence, and the ready set a partial index. Details and the schema: [`docs/design.md`](docs/design.md) §8.1.

## Assumptions
Where the exercise is silent or open, we chose as below. Each row is in the "Beyond the exercise" table of [`docs/tradeoffs.md`](docs/tradeoffs.md), and its reasoning in [`docs/decisions.md`](docs/decisions.md).

| Topic | Our choice | Decision |
|---|---|---|
| Empty `steps` | Rejected: such a run would count as `succeeded` at once | D-009 |
| Missing `priority` | Rejected; there is no default | D-029 |
| Names and step ids | Also limited to ASCII letters, digits, `.`, `-`, `_` and inner spaces | D-037 |
| Sizes | At most 1,000 steps, 1,000 dependencies per step, 128-character ids, 1 MB bodies | D-039, D-045 |
| Unknown or repeated fields, wrong JSON types | Wrong types and repeated fields rejected everywhere; unknown fields rejected only when registering | D-030, D-038, D-048 |
| Registering a name twice | Rejected with `409`; definitions can't be updated | D-005, D-043 |
| When a run is `failed` | Only when nothing can progress any more: no step `pending` or `in_progress`, and at least one `failed` or `blocked` | D-004 |
| "Runnable again later" | A failed attempt with attempts left is claimable at once | D-010 |
| `requestId` scope | The pair `(workflowName, requestId)` is the idempotency key | D-006 |
| `requestId` matching | Compared exactly as sent: never trimmed, case-sensitive | D-052 |
| Reading a definition | Added `GET /workflows/{workflowName}` | D-033 |
| Claiming from any run | Added `POST /claims` next to the required claim within one run; the least recently served ready run goes first | D-058 |
| Claim order across runs | The exercise's order (priority, then `stepId`) applies within one run. `POST /claims` takes turns between runs, so it can return a lower-priority step from one run before a higher-priority step from another | D-058, issue #16 |

Also assumed:
- **No authentication** (D-022): anyone can call the API, and `workerId` is trusted as sent.
- **No timeouts or leases** (D-018): if a worker disappears while holding a step, that step and its run never finish.
- **Ids in the URL** (D-020), as described under [API](#api).
- **Not built** ([`docs/spec.md`](docs/spec.md) §7): a UI, durable storage, cancelling runs, workflow versioning, manual retries, long polling. The production section below says how each would be added.

## Trade-offs
The most significant ones; every active decision has its row in [`docs/tradeoffs.md`](docs/tradeoffs.md).

| Choice | Gives up | In production |
|---|---|---|
| In-memory storage behind ports (D-002) | Durability, more than one instance; runs are never removed | PostgreSQL adapters behind the same ports; archive finished runs |
| One lock per run, held by the store (D-003, D-072) | Works in one process only; operations on one run wait for each other | Row lock on the run |
| Run fails only when nothing can progress (D-004) | Clients learn of a lost run later than at the first failure | Alert on the first failed step |
| Immediate retry (D-010) | A struggling dependency is hit again at once | Backoff with jitter, as a next-eligible time per step |
| No timeouts or leases (D-018) | A vanished worker leaves its step and run unfinished | Leases with heartbeats |
| Claim from any run by turns (D-058) | Each claim looks at every run, finished ones included; turns ignore run size and priority; workers still poll | A ready-step index and a turn table with `SKIP LOCKED`; long polling |
| Repeated completion is a `409` (D-019) | After a lost reply, a worker can't tell "already recorded" from "rejected" | Accept an identical repeat with `200` |
| Strict JSON, no type conversion (D-030, D-048) | Clients that send `"10"` for a number must fix their code | No change needed |

## Production evolution
Short answers to the exercise's follow-up questions. The full design is in [`docs/design.md`](docs/design.md) §8.

**Making claims safe across several instances** (§8.1). Move state into PostgreSQL behind the same repository interfaces; the domain code does not change. A change becomes a transaction inside the adapter's `update`: it locks the run's row (`SELECT … FOR UPDATE`), loads it with `Run.restore`, applies the same domain method and writes the changed rows from `Run.snapshot()`. Idempotent start becomes `INSERT … ON CONFLICT DO NOTHING` on a unique `(workflow_name, request_id)`, and the ready set a partial index on runnable steps. A claim from any run picks its run with `FOR UPDATE SKIP LOCKED`, the database form of today's `tryLock`. Sticky routing or a Redis lock in front of memory would still lose state on a crash.

**Persisting state and recovering after a crash** (§8.2). With every change committed in a transaction, state survives a restart. The remaining gap is a worker that dies holding a claim: each claim gets a lease, workers extend it with heartbeats, and an expired lease counts as a failed attempt, so a step that keeps crashing workers ends `failed` instead of looping. The `attemptNumber` check already acts as a fencing token: a slow worker returning after its step was re-claimed is rejected with `ATTEMPT_MISMATCH`.

**Observability, audit history and replay** (§8.3). Today: one structured log line per step transition and in-process counters. Next: a `step_attempt` table written in the same transaction as each transition (the audit history), optionally an append-only event log that rebuilds state by replaying events through the same domain methods, published through a transactional outbox. Metrics worth adding: queue depth, time from runnable to claimed, age of the oldest claim, retry rate.

**Timeouts, stuck steps and manual retries** (§8.4). Timeouts come from the leases above, with an optional per-step timeout. An admin endpoint lists `in_progress` steps older than a threshold. A manual retry moves a `failed` step back to `pending` with extra attempts and un-blocks its dependents, recorded in the audit log. Retry backoff replaces the immediate retry.

Also designed but not built: updating definitions through versions (§8.5), and long polling so idle workers wait instead of polling (§8.6).

## Known behaviour
- `GET /workflows/a;b` answers as for workflow `a`: Spring strips matrix parameters from the path. Names can't contain `;` (D-037), so nothing stored is hidden, but the request is not rejected (issue #18).
- Health is the only Actuator endpoint exposed. Counters are kept in-process, and `/actuator/metrics` is deliberately not exposed (D-071).
- Counts and timings in this README are snapshots, measured when it was written.

## Tests and quality
- **841 tests**, all green. Each test-plan row has at least one test named after its ID, for example `@DisplayName("T-21 …")`, so [`docs/test-plan.md`](docs/test-plan.md) maps every rule to the test that proves it.
- **Domain logic** is tested with plain JUnit 5, no Spring context. **API tests** use MockMvc for status codes and bodies; container-level errors use a real Tomcat.
- **Acceptance:** `AcceptanceScenarioTest` sends the exercise's example bodies byte for byte and checks every response, then runs the lifecycle to the end, in both a success and a failure variant.
- **Concurrency** is tested with real threads behind a `CountDownLatch` start gate: simultaneous starts with one `requestId`, claims, completions, claims from any run, and a mixed stress test. A randomized test replays 200 seeds and checks the run's invariants after every operation.
- **Architecture:** an ArchUnit test keeps `domain` free of anything outside `java.*`, stops `api` calling `persistence`, and lets only each store's owning service use it.
- **Coverage gate:** JaCoCo fails `./mvnw test` if `domain` line coverage drops below 90 % (measured 99.77 %).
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
