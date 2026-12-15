# Persistent Workflow Scheduler

A backend service that stores workflow definitions (steps and the dependencies between them), starts runs, lets workers claim the steps that are ready, records each attempt's result with retries, and reports run summaries.

| | |
|---|---|
| **Stack** | Java 21, Spring Boot 4.2, Maven wrapper. No Docker, no database needed |
| **Storage** | In memory, behind repository interfaces built so that a PostgreSQL adapter can replace it ([why](#storage-and-consistency-today)) |
| **Scaling** | One instance today; many stateless instances over PostgreSQL in production ([how](#scaling-in-production)) |
| **Quality** | 844 tests, every rule mapped to a test ID, 99.8 % domain line coverage, concurrency tests with real threads |
| **Exercise** | Kept word for word in [`docs/assessment.md`](docs/assessment.md) |
| **Built with** | An AI coding agent, inside guardrails I set; the decisions are mine ([how](#how-i-built-this-with-ai)) |

**Contents:** [Reviewing in 10 minutes](#reviewing-in-10-minutes) · [Quick start](#quick-start) · [How it works](#how-it-works) · [Architecture](#architecture) · [API](#api) · [Walk-through](#walk-through) · [Storage and consistency today](#storage-and-consistency-today) · [**Scaling in production**](#scaling-in-production) · [Assumptions](#assumptions) · [Trade-offs](#trade-offs) · [Tests and quality](#tests-and-quality) · [How I built this with AI](#how-i-built-this-with-ai) · [Project layout and docs](#project-layout-and-docs)

---

## Reviewing in 10 minutes
A suggested path through the submission, most important first:

1. **Run it.** `./mvnw test` builds and runs all 844 tests in about 15 seconds (JDK 21; see [Quick start](#quick-start)).
2. **Read [`Run.java`](src/main/java/com/kjhaveri/scheduler/domain/Run.java).** It is the core: claim order, completion with retries, transitive blocking, and the derived run status. Everything else in `domain` supports it.
3. **See how changes stay consistent.** [`RunService`](src/main/java/com/kjhaveri/scheduler/application/RunService.java) does lock → one domain method → save; [`InMemoryRunRepository`](src/main/java/com/kjhaveri/scheduler/persistence/InMemoryRunRepository.java) holds the lock per run.
4. **Check the exercise's example.** [`AcceptanceScenarioTest`](src/test/java/com/kjhaveri/scheduler/api/AcceptanceScenarioTest.java) sends its request bodies byte for byte, or follow the [curl walk-through](#walk-through).
5. **The follow-up questions** (many instances, crash recovery, audit and replay, timeouts) are answered in [Scaling in production](#scaling-in-production), with detail in [`docs/design.md`](docs/design.md) §8.
6. **How it was built:** [How I built this with AI](#how-i-built-this-with-ai).

The `docs/` folder and the `D-0xx` references in code comments are the decision trail behind the code. You don't need them to review it.

---

## Quick start
**Requirements:** JDK 21, plus network access the first time, when the Maven wrapper downloads Maven 3.10.2.

```bash
git clone https://github.com/aka-LP-iter/persistent-workflow-scheduler.git
cd persistent-workflow-scheduler
./mvnw test                        # build, run all tests and the coverage check
./mvnw spring-boot:run             # start the service on http://localhost:8080
```

```bash
curl -s localhost:8080/actuator/health
# {"groups":["liveness","readiness"],"status":"UP"}
```

> [!TIP]
> If `java -version` does not show 21, point `JAVA_HOME` at a JDK 21 first, for example `export JAVA_HOME=/opt/homebrew/opt/openjdk@21` with Homebrew on macOS. On Windows, use `mvnw.cmd`. Run one test class with `./mvnw test -Dtest=RunClaimTest`. The coverage report is at `target/site/jacoco/index.html`.

---

## How it works

### A workflow is a graph of steps
The exercise's example, `model-publish`. An arrow means "must succeed before". When several steps are ready, a worker gets the **higher priority first**, then the **smaller `stepId`**.

```mermaid
flowchart LR
    LM["load-model<br/>priority 10 · 1 attempt"]
    VS["validate-schema<br/>priority 9 · 2 attempts"]
    WA["write-audit<br/>priority 5 · 1 attempt"]
    PM["persist-metadata<br/>priority 8 · 1 attempt"]
    PE["publish-event<br/>priority 7 · 1 attempt"]
    LM --> VS
    LM --> WA
    VS --> PM
    PM --> PE
    WA --> PE
```

### Each step moves through five statuses
A step is claimable only when all its dependencies have succeeded. A failure with attempts left puts the step back to `pending` at once. A final failure blocks every step downstream of it, transitively, in the same operation.

```mermaid
stateDiagram-v2
    direction LR
    [*] --> pending
    pending --> in_progress: claim (all dependencies succeeded)
    in_progress --> succeeded: success
    in_progress --> pending: fail, attempts left
    in_progress --> failed: fail, no attempts left
    pending --> blocked: a dependency failed or is blocked
    succeeded --> [*]
    failed --> [*]
    blocked --> [*]
```

The **run status** is worked out from its steps on every read, never stored (D-004):

| Run status | When |
|---|---|
| `succeeded` | every step `succeeded` |
| `failed` | nothing can progress any more: no step `pending` or `in_progress`, and at least one `failed` or `blocked` |
| `running` | anything else, so independent branches finish after a failure elsewhere |

### Workers pull work
Workers are plain HTTP clients. They claim steps, do the work, and report back. The `attemptNumber` returned by a claim must come back with the completion, so a late reply from an old attempt is rejected.

```mermaid
sequenceDiagram
    autonumber
    participant W as Worker
    participant S as Scheduler
    W->>S: POST /runs/run-1/claims {workerId, maxCount}
    S-->>W: [{stepId: "load-model", attemptNumber: 1}]
    Note over W: does the work
    W->>S: POST /runs/run-1/steps/load-model/completions {workerId, attemptNumber: 1, result}
    S-->>W: step status and run status
    Note over S: dependents whose dependencies have all succeeded become claimable
```

---

## Architecture
Dependencies point inward. `domain` is pure Java with no Spring, no clocks and no I/O, and an ArchUnit test enforces it. Each platform owns its data, and calls go one way: Dispatch → Run → Workflow (D-056).

```mermaid
flowchart TB
    subgraph API["api: controllers, DTOs, GlobalErrorHandler"]
        WC[WorkflowController]
        RC[RunController]
        DC[DispatchController]
    end
    subgraph APP["application: one service per platform"]
        DS["DispatchService<br/>claim from any run"]
        RS["RunService<br/>start, claim, complete, summary"]
        WS["WorkflowService<br/>register, read"]
    end
    subgraph DOM["domain: pure logic"]
        RUN["Run aggregate<br/>ready set, transitions, blocking"]
        VAL["DefinitionValidator<br/>+ CycleDetector"]
        PORTS[["RunRepository<br/>WorkflowDefinitionRepository"]]
    end
    subgraph PER["persistence: swappable adapters"]
        MEM["In-memory today"]
        PG["PostgreSQL in production"]
    end
    WC --> WS
    RC --> RS
    DC --> DS
    DS --> RS --> WS
    RS --> RUN
    WS --> VAL
    RS --> PORTS
    WS --> PORTS
    MEM -. implements .-> PORTS
    PG -. implements .-> PORTS
    style PG stroke-dasharray: 5 5
```

**One rule keeps every change consistent:** a run is one aggregate, and every change is *lock the run → apply one domain method → save*, inside the run's lock. A domain method checks every guard before it changes anything, so a rejected request never leaves a half-applied run.

---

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

**Errors** share one body. `details` appears only when a definition is rejected, and lists every problem found (up to 100):
```json
{ "code": "STEP_NOT_IN_PROGRESS", "message": "The step is not in progress" }
```

| Status | Means | Examples |
|---|---|---|
| `400` | Bad input | blank `workerId`, `maxCount` ≤ 0, invalid `result`, a cycle in the definition |
| `404` | Unknown id | unknown `workflowName`, `runId` or `stepId` |
| `409` | Conflicts with current state | name already registered; completion with the wrong status, worker or attempt |

**Ids live in the URL** (D-020), so the run endpoints' bodies carry only the other fields. The exercise's example bodies, which also include `workflowName` or `runId`, still work: those endpoints ignore unknown fields, and the URL wins (D-038).

---

## Walk-through
The exercise's example, run against a freshly started service. Responses are shown as `#` comments.

<details>
<summary><b>Show the full curl walk-through</b> (register, start, claim, complete, retry, summary)</summary>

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
</details>

---

## Storage and consistency today
**In memory** (D-002), behind two repository interfaces in `domain`: `WorkflowDefinitionRepository` and `RunRepository`. The in-memory implementations in `persistence` are the only storage code. State is lost on restart, and only one instance can run at a time.

How claims and updates stay safe with many workers on one instance:

| Concern | How it is handled today | Proved by |
|---|---|---|
| Two workers claim the same step | One lock per run, held by the store; claim runs inside it (D-003, D-072) | `ConcurrentClaimTest` |
| Two completions of one attempt | Same lock; the second sees the step is no longer `in_progress` and gets a `409` | `ConcurrentCompleteTest` |
| Duplicate start requests at the same moment | Atomic put-if-absent on the `(workflowName, requestId)` key | `ConcurrentStartRunTest` |
| Workers on different runs slowing each other | Runs never share a lock | `InMemoryRunRepositoryTest` ("each run has its own lock") |
| All of the above at once | 8 threads claim and complete at random over 30 runs; every invariant holds | `ConcurrentStressTest` (T-103) |
| Claim from any run stuck behind a busy run | `tryLock`: a busy run is skipped, never waited for (D-058) | `ConcurrentDispatchTest` |
| A database adapter needing domain changes | `RunRepository.read` / `update` run the caller's work under the lock, as a transaction would; `Run.snapshot()` and `Run.restore` turn a run into plain values and back | `SnapshotStoreTest` (T-115) |

---

## Scaling in production
The production design changes the **storage adapter and the deployment**, not the domain or the services. Every rule above stays in `domain`; PostgreSQL takes over state and locking. Full design, schema and SQL: [`docs/design.md`](docs/design.md) §8.

### Target topology

```mermaid
flowchart LR
    subgraph Clients
        C["Clients<br/>register, start runs"]
        W["Worker pool<br/>claim, complete, heartbeat"]
    end
    LB[Load balancer]
    subgraph Svc["Scheduler: N stateless instances"]
        I1[instance 1]
        I2[instance 2]
        I3[instance N]
    end
    subgraph DB["PostgreSQL"]
        T[("workflow_definition<br/>workflow_run<br/>step_state<br/>step_attempt<br/>outbox")]
    end
    J["Lease reaper<br/>scheduled job"]
    K[["Kafka: run and step events"]]
    M["Metrics, logs, traces"]
    C --> LB
    W --> LB
    LB --> Svc
    Svc -->|"one transaction per change,<br/>row lock on the run"| T
    J -->|"expired lease = failed attempt"| T
    T -->|"transactional outbox"| K
    Svc -.-> M
```

### What changes, concern by concern

| Concern | Today (one instance) | In production (many instances) | Design |
|---|---|---|---|
| **State** | `ConcurrentHashMap`s, lost on restart | PostgreSQL tables; every change commits in one transaction | §8.1 |
| **Run lock** | `ReentrantLock` per run | `SELECT … FOR UPDATE` on the run's row; all instances serialize on it | §8.1 |
| **Idempotent start** | Atomic put-if-absent | `UNIQUE (workflow_name, request_id)` + `INSERT … ON CONFLICT DO NOTHING` | §8.1 |
| **Run ids** | In-process counter | Database sequence | §8.1 |
| **Ready set** | Sorted set inside the run | Partial index on `pending` steps with no unmet dependencies | §8.1 |
| **Claim from any run** | `tryLock`, skip busy runs | `FOR UPDATE SKIP LOCKED` + a `run_turn` table for fairness | §8.1 |
| **One very hot run** | Workers on that run wait for its lock | Lock step rows instead: `… ORDER BY priority DESC, step_id LIMIT n FOR UPDATE SKIP LOCKED` | §8.1 |
| **Crashed worker** | Its step stays `in_progress` forever (D-018) | Lease per claim, extended by heartbeats; an expired lease counts as a failed attempt | §8.2 |
| **Late reply from an old attempt** | Rejected by the `attemptNumber` check | Same check, now acting as a fencing token after lease expiry | §8.2 |
| **Retries** | Claimable again at once (D-010) | `not_before` time with backoff and jitter | §8.4 |
| **Audit and replay** | One structured log line per transition | `step_attempt` table in the same transaction; optional event log replayed through the same domain methods | §8.3 |
| **Events to other systems** | None | Transactional outbox → Kafka: never lost, never sent for a rolled-back change | §8.3 |
| **Observability** | In-process counters, health endpoint | Prometheus metrics: queue depth, runnable-to-claimed latency, oldest claim age, retry rate; `runId` in log MDC; trace ids | §8.3 |
| **Stuck steps, manual retry** | Not built | Admin endpoint listing old claims; manual retry un-blocks dependents | §8.4 |
| **Idle workers** | Poll and get `[]` | Long polling on `POST /claims`, woken by `LISTEN`/`NOTIFY`; a message queue at larger scale | §8.6 |
| **Changing a definition** | Rejected with `409` (immutable) | Versions: `(workflow_name, version)`; runs keep the version they started on | §8.5 |

### One claim in production

```mermaid
sequenceDiagram
    participant W as Worker
    participant I as Any instance
    participant DB as PostgreSQL
    W->>I: POST /runs/{runId}/claims
    I->>DB: BEGIN
    I->>DB: SELECT … FROM workflow_run WHERE run_id = ? FOR UPDATE
    I->>DB: load step_state rows
    Note over I: Run.restore → run.claim(...) → Run.snapshot()<br/>same domain code as today
    I->>DB: UPDATE changed step_state rows (status, attempt, worker, lease_expires_at)
    I->>DB: INSERT step_attempt, outbox rows
    I->>DB: COMMIT
    I-->>W: [{stepId, attemptNumber}]
```

### A path in stages
Each stage can ship on its own:

1. **Durable, still one instance.** Add the PostgreSQL adapters behind the existing ports. State survives restarts.
2. **Many instances.** Run N copies behind a load balancer. Row locks, the unique key and `SKIP LOCKED` replace the in-process locks.
3. **Self-healing.** Leases with heartbeats and a reaper, retry backoff, an admin view of stuck steps.
4. **Observable and integrated.** `step_attempt` audit table, outbox to Kafka, Prometheus metrics and alerts.
5. **High throughput.** Long polling, then pushing runnable steps to a queue, and row-level claims for very busy runs.

> [!NOTE]
> **Why the domain does not change.** The PostgreSQL adapter's `update` opens a transaction where the in-memory one takes a lock, loads with `Run.restore`, and writes back from `Run.snapshot()`. A test-only store that keeps nothing but snapshots already runs `RunService` unchanged (T-115, D-072). Rejected options: sticky routing and a Redis lock in front of memory both still lose state on a crash.

---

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
- **No timeouts or leases** (D-018): if a worker disappears while holding a step, that step and its run never finish. Production adds leases ([above](#what-changes-concern-by-concern)).
- **Ids in the URL** (D-020), as described under [API](#api).
- **Not built** ([`docs/spec.md`](docs/spec.md) §7): a UI, durable storage, cancelling runs, workflow versioning, manual retries, long polling. [Scaling in production](#scaling-in-production) says how each would be added.

---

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

### Known behaviour
- `GET /workflows/a;b` answers as for workflow `a`: Spring strips matrix parameters from the path. Names can't contain `;` (D-037), so nothing stored is hidden, but the request is not rejected (issue #18).
- Health is the only Actuator endpoint exposed. Counters are kept in-process, and `/actuator/metrics` is deliberately not exposed (D-071).
- Counts and timings in this README are snapshots, measured when it was written.

---

## Tests and quality

| Kind | What it covers |
|---|---|
| **Traceable** | Every test-plan row has at least one test named after its ID, for example `@DisplayName("T-21 …")`, so [`docs/test-plan.md`](docs/test-plan.md) maps each rule to the test that proves it. 844 tests, all green |
| **Domain** | Plain JUnit 5, no Spring context |
| **API** | MockMvc for status codes and bodies; container-level errors use a real Tomcat |
| **Acceptance** | `AcceptanceScenarioTest` sends the exercise's example bodies byte for byte and checks every response, then runs to the end in a success and a failure variant |
| **Concurrency** | Real threads behind a `CountDownLatch` start gate: duplicate starts, claims, completions, claims from any run, and a mixed stress test |
| **Randomized** | 200 seeds; the run's invariants are checked after every operation |
| **Architecture** | ArchUnit keeps `domain` free of anything outside `java.*`, stops `api` calling `persistence`, and lets only each store's owning service use it |
| **Coverage gate** | JaCoCo fails `./mvnw test` if `domain` line coverage drops below 90 % (measured 99.77 %) |
| **Performance sanity** | T-107, service level, dev Mac, measured at slice 06 close: claim and complete p99 ≤ 6 µs, summary 19 µs, a failure that blocks 999 steps 550 µs, a claim from any run over 1,000 ready runs 133 µs (503 µs with 10,000 finished runs). Target: under 50 ms |

---

## How I built this with AI
I used an AI coding agent (Claude Code) for most of the drafting: research notes, plans, code, tests and reviews. My part was the decisions, and the guardrails that kept the agent's output honest. The process is all in the repo: one branch and pull request per slice, and each slice's research, plan, review and handoff under [`docs/features/`](docs/features/).

### How the work was split
| I did | The agent did |
|---|---|
| Split the exercise into slices ([`docs/slices.md`](docs/slices.md)) and made the choices: 73 entries in [`docs/decisions.md`](docs/decisions.md), each with what it gives up in [`docs/tradeoffs.md`](docs/tradeoffs.md) | Researched each slice and drafted a plan for it |
| Approved each plan and each merge to `main`. Slices 08 and 09, small follow-ups, skipped the plan phase by my choice, as their handoffs record | Wrote the tests first, then the code, following the approved plan |
| Decided every review finding: fix now, defer to a GitHub issue, or accept and record | Reviewed each slice's diff in a fresh session, against the exercise, the spec and the test plan |

### The guardrails
The rules live in [`AGENTS.md`](AGENTS.md), which the agent reads first in every session.
- **The exercise outranks everything.** It is kept word for word in [`docs/assessment.md`](docs/assessment.md). If any doc or planned change contradicts it, the agent stops and asks.
- **Small slices, fresh context.** Each slice goes research → plan → implement → review → close, and each phase runs in a new session that reads only the docs that slice needs. This keeps the context small and stops drift.
- **Checks the agent can't talk its way past.** ArchUnit enforces the layering, JaCoCo fails the build below 90 % domain coverage, every rule in the test plan maps to a named test, and concurrency tests must pass three runs in a row.
- **Decisions change only by a new entry.** Old entries are superseded, never edited, so the reasoning behind each choice stays visible.
- **Mistakes become rules.** When the agent repeats a mistake, a line goes into the "Lessons learned" list in `AGENTS.md`, so later slices avoid it.

### What the reviews caught
Real findings, each fixed before its slice merged unless noted. The full reviews are in `docs/features/*/review.md`.
- **Slice 04 (S-2):** a late success on one branch of a diamond, after a final failure on the other branch, would have half-applied and returned a 500 once blocking existed. Recorded as issue #13; fixed and tested in both directions in slice 05.
- **Slice 05 (S-1):** "impossible" guards could throw after a step had already changed, leaving a half-applied run. The fix, "check every guard before the first change", became a lesson in `AGENTS.md` and is tested by `RunCompleteAtomicityTest`.
- **Slice 06 (M-1):** an unsupported HTTP version, a client error, was answered `500`.
- **Slice 08 (S-1):** `Run.restore` accepted stored states that the state machine can never reach.

### What I would tell a team adopting this
- The agent drafts fast but rarely notices when it is wrong. The value is in the gates and the independent review, not in the prompts.
- Write the requirements and decisions down where the agent reads them. Anything that is only in your head does not exist for it.
- The cost is documentation. For a team I would keep the gates and the review phase, and slim the per-slice files.

---

## Project layout and docs
Base package `com.kjhaveri.scheduler`:

| Package | Holds |
|---|---|
| `domain/` | Pure logic, no Spring: definitions and their validator (with cycle detection), the `Run` aggregate and its step state transitions, the claim order, and the repository interfaces (ports) |
| `application/` | One service per platform: `WorkflowService`, `RunService`, `DispatchService`. Calls the repositories, which hold the run lock; logs transitions and counts them |
| `persistence/` | In-memory implementations of the repository interfaces |
| `api/` | Controllers, request and response types, and `GlobalErrorHandler`, which maps every error code to an HTTP status |

| Doc | Read it for |
|---|---|
| [`docs/assessment.md`](docs/assessment.md) | The original exercise. Outranks every other doc |
| [`docs/design.md`](docs/design.md) | Architecture, storage, concurrency, and the **production design** (§8) |
| [`docs/state-machine.md`](docs/state-machine.md) | Step and run states, transitions, invariants |
| [`docs/spec.md`](docs/spec.md) | Operations, API contracts, error codes, rules, non-functional requirements |
| [`docs/tradeoffs.md`](docs/tradeoffs.md) | For every active decision: what it gives up, and what replaces it in production |
| [`docs/decisions.md`](docs/decisions.md) | Every decision (D-xxx), with its reasoning and status |
| [`docs/test-plan.md`](docs/test-plan.md) | Every rule mapped to a test ID |
| [`docs/slices.md`](docs/slices.md), [`docs/features/`](docs/features/) | The build plan, and each slice's research, plan, progress, review and handoff |
