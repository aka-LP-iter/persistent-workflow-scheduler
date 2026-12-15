# Design

## 1. Shape of the system
A single Spring Boot HTTP service (D-001). Workers are HTTP clients that poll for claims, from one run or from any run (D-058), and post `completions`. State lives in memory (D-002).

```mermaid
flowchart TB
    HTTP([HTTP]) --> API["api<br/>controllers, DTOs, error handler"]
    API --> APP["application<br/>WorkflowService, RunService, DispatchService<br/>one per platform, D-056"]
    APP --> DOM["domain<br/>WorkflowDefinition, DefinitionValidator, Run, StepState, ClaimOrder, ports"]
    PER["persistence<br/>InMemoryWorkflowDefinitionRepository, InMemoryRunRepository"] -. implements ports .-> DOM
```

Dependencies point inward. `domain` has no Spring imports, enforced by an ArchUnit test (NFR-17).

**Platforms (D-056).** Across the layers, the service has three platforms. Each owns its data, and every change to that data goes through its service:

| Platform | Service | Owns (its store) | Changes it through |
|---|---|---|---|
| Workflow | `WorkflowService` | definitions (`WorkflowDefinitionRepository`) | register |
| Run | `RunService` | runs, their steps and ready sets, each run's lock, the `(workflowName, requestId)` index (`RunRepository`) | start, claim within one run, complete |
| Dispatch | `DispatchService` | the turn order: `lastServed` per run, in its own map | claim from any run |

Calls go one way: Dispatch → Run → Workflow. Run reads a definition once, when a run starts, and keeps a snapshot. Dispatch never touches a step: it claims through `RunService`, like a worker. An ArchUnit test checks that only the owning service uses a store (T-54).

## 2. Main types (domain)
| Type | Kind | Responsibility |
|---|---|---|
| `StepDefinition` | record | `stepId`, `priority`, `maxAttempts`, `Set<String> dependencies` |
| `WorkflowDefinitionDraft`, `StepDefinitionDraft` | records | unvalidated input with nullable fields; the api maps its request to these (D-034) |
| `WorkflowDefinition` | record | name + ordered steps; built only through the validator, so it is always valid; enforced by an ArchUnit rule (D-042) |
| `CycleDetector` | class | Kahn's algorithm, called by the validator (D-042) |
| `DefinitionValidator` | class | turns a `WorkflowDefinitionDraft` into a `WorkflowDefinition`; collects every validation error (spec §4.1), detects cycles |
| `StepStatus`, `RunStatus` | enums | the statuses in state-machine.md |
| `StepState` | class (mutable inside the aggregate only) | status, `attemptCount`, `lastWorkerId`, `unmetDependencies` (D-054); one method per transition, each checking the current status |
| `Run` | aggregate | `runId`, `workflowName`, `requestId`, definition snapshot, `Map<String, StepState>`, the ready set (D-054), `version` (starts at 0; each method that changes state adds 1 once per call, only if it changed something, D-060); methods `claim(workerId, maxCount)`, `complete(stepId, workerId, attemptNumber, result)`, `hasRunnableSteps()`, `status()`, `summary()`, `snapshot()`, and `static restore(RunSnapshot)`, which rebuilds a run from stored values after checking them against I-1 to I-6 (D-072) |
| `RunSnapshot` | record | what a store keeps about a run: ids, definition, `version`, and per step `status`, `attemptCount`, `lastWorkerId`. The ready set and unmet counts are derived on restore, never stored (D-072) |
| `ClaimOrder` | comparator | the claim order rule: priority desc, then stepId asc (R-3). The ready set is sorted by it, so the rule has one home (D-054) |
| `DomainException` + `ErrorCode` | exception + enum | every rule violation; `api` maps codes to HTTP status |
| `WorkflowDefinitionRepository`, `RunRepository` | interfaces (ports) | storage, implemented in `persistence`. `RunRepository` reaches a run only through `read` and `update`, which run the caller's function under the run's lock (D-072) |

The `Run` precomputes a reverse dependency map (step → its dependents) at creation. A success uses it to update its dependents' `unmetDependencies` (D-054), and a final failure uses it for blocking.

## 3. Storage (D-002)
- `InMemoryWorkflowDefinitionRepository`: `ConcurrentHashMap<String, WorkflowDefinition>`; `putIfAbsent` makes duplicate registration atomic.
- `InMemoryRunRepository` (D-057 from slice 03, then D-072 from slice 08):
  - `ConcurrentHashMap<String, RunEntry>` by `runId`, where an entry holds the `Run` and its lock, created together
  - `ConcurrentHashMap<IdempotencyKey, String>` mapping `(workflowName, requestId)` → `runId`
  - Start run uses `computeIfAbsent` on the idempotency map so two simultaneous starts create exactly one run, with its lock (NFR-3).
  - `runIds()` copies the key set of the run map: every run id, weakly consistent, so a run created during the call may be missing (D-063).
  - `read` and `update` (D-072) take the entry's lock (wait or skip), apply the function, and release it. The entry holds the `Run` object itself, so `update` has nothing to copy: the change is stored as it is applied, and `afterSave` runs next, still under the lock. It never calls `Run.snapshot` or `Run.restore`; a database adapter does (§8.1).
  - `findLock(runId)` is public on this class but not on the port: tests use it to make a run busy or to check who holds the lock.
- `DispatchService` keeps `ConcurrentHashMap<String, Long>` of `lastServed` per `runId` and an `AtomicLong` turn counter (D-058). Not behind a port: it is a hint, and losing it on restart costs fairness only.
- Each `Run` keeps the definition it started with as its snapshot. The repository stores the `Run` itself, not a copy, so it is only used under its lock (D-051). Nothing outside the aggregate holds references to its `StepState`s.

## 4. Concurrency (D-003)
- One lock per run, owned by the store (D-072). In memory it is a `ReentrantLock` stored with the run and created with it; in a database it is the run row's lock (§8.1). `RunService` never sees it.
- `RunService.withRunLock(runId, mode, fn)` is the only way to read a run: it calls `repository.read`, which locks → loads → applies `fn` → unlocks (in `finally`). Empty under wait mode means the run is unknown → `404 RUN_NOT_FOUND`; under skip mode, unknown or busy. It does not save.
- Claim and complete go through one method, `changeRun`, which calls `repository.update`: the store applies the change and saves the run before unlocking (D-051), then calls back so `RunService` writes the change's `step_transition` log lines, still before unlocking (D-061). It is the only way to change a run.
- Both methods take a lock mode, `RunRepository.LockMode` (D-063): wait (`lock()`) for start, summary, claim within one run and complete; skip (`tryLock()`, giving nothing for a busy run) for `runsWithRunnableSteps()` and `tryClaim`.
- Claims on different runs never share a lock (NFR-2). A run lock is the only lock in the service.
- A claim from any run uses `tryLock`: a run that another operation holds is skipped, never waited for (D-058), and left out for the rest of that claim (D-066). It holds one run lock at a time, so it can't deadlock.
- A run change updates nothing outside the run. `DispatchService` updates its own `lastServed` map after a turn, outside any run lock. So two claims from any run at the same moment can read the same `lastServed` values and serve the same run first; turn order is exact only between claims that do not overlap (D-065).
- Reads (`summary`) also take the lock, so they never see a half-applied claim or cascade. Contention is per run and operations are microseconds, so this is cheap and keeps reasoning simple.
- Why not `synchronized` on the `Run` object: a lock keyed by id maps one-to-one onto a database row lock later (§8).

## 5. Key algorithms
**Validation and cycle detection** (NFR-8)
1. Check names, ids, allowed characters (D-037), duplicates, `maxAttempts`, `priority` present (D-029), limits, unknown and self dependencies. Collect all errors, in the order and format of D-031 and D-046. Messages do not repeat client values (D-046). Keep the first 100 and count the rest (D-040).
2. Unless there are duplicate step ids (D-031), `CycleDetector` runs: cycle detection with Kahn's algorithm over known, non-self edges: repeatedly remove steps with zero unmet dependencies. If any remain, the remaining steps are in or behind a cycle → `DEPENDENCY_CYCLE` (message lists the remaining step ids). O(V + E).

**Readiness (D-054)**
- Each step keeps `unmetDependencies`: how many of its distinct dependencies have not `succeeded`. Set when the run is created, from the stored definition, whose dependencies are already de-duplicated (D-014, D-034).
- Each run keeps a ready set: its runnable steps in a `TreeSet` sorted by `ClaimOrder`. A step is in it exactly when it is `pending` with `unmetDependencies == 0` (I-10).
- Start: steps with no dependencies go in. T1 takes the step out. T2 lowers each dependent's count by one, and a dependent that reaches 0 goes in. T3 puts the step back. T4 and T5 leave the set alone: a blocked step has a dependency that never succeeded, so it was never in the set. That is asserted, not handled.
- `hasRunnableSteps()` is "the ready set is not empty". A finished run's set is always empty, so a claim on it returns `[]` with no special case (D-007).

**Claim within one run**
1. Take the first `maxCount` steps of the ready set.
2. Apply T1 to each. Return `(stepId, attemptNumber)` in the same order.

Cost O(k log n) for k claimed steps. A success costs O(d log n) for d dependents. The full scan this replaces (steps that are `pending` with all dependencies `succeeded`, sorted) stays in the tests as an oracle: after every operation the ready set must equal it (T-104).

**Claim from any run (D-058)**
`DispatchService` does this, using only `RunService`:
1. Ask `RunService.runsWithRunnableSteps()`. It `tryLock`s each run, reads `hasRunnableSteps()`, and leaves out runs whose lock is held.
2. Order those runs by `lastServed`, lowest first. A run never served counts as 0. Ties go by `runId` compared as text (D-064); they only happen between never-served runs, because every turn gets a new counter value.
3. Go through them in that order. For each, `RunService.tryClaim(runId, workerId, 1)`: `tryLock`, then the claim within one run for one step. A busy run, or one drained since step 1, gives nothing and is passed over. Each run that gives a step gets the next counter value as its `lastServed`.
4. Repeat the pass over the runs that gave a step, until `maxCount` steps are claimed or a pass claims nothing.
5. Return the claimed steps, each with its `runId`, in the order claimed.

- Runs take turns one step at a time, so neither a big run nor a big `maxCount` can hold up a small run. A run that waits has the lowest `lastServed`, so it goes before any run served after it (NFR-23), for claims that do not overlap (D-065). A run skipped as busy misses only the rest of that claim, and still has the lowest `lastServed` for the next one (D-066).
- Priority orders steps within a run only. Priorities in different workflows are set by different clients and can't be compared.
- One run lock is held at a time, and never waited for.
- Cost: one `tryLock` per run for step 1, finished runs included, plus one per step claimed. Fine for the NFR-9 target of 1,000 ready runs. The Run platform could keep its own set of unfinished runs if this grows.
- Workers should ask for as many steps as they have free slots, so they never hold a step they can't start yet.

**Complete**
1. Checks in the D-017 order.
2. Apply T2, T3 or T4.
3. On T4, breadth-first walk of the reverse dependency map; every `pending` dependent becomes `blocked` (T5). Each step is visited once.

## 6. Error handling (D-008)
- Domain and application code throw `DomainException(ErrorCode, message, details)`. Each detail is an `ErrorDetail(DetailCode, message, field)`.
- `domain/ErrorCode` holds top-level business codes only. HTTP-level codes such as `METHOD_NOT_ALLOWED` are in `api/ApiErrorCode` (D-041). Validation problem codes (spec §4.1) are a separate `DetailCode` enum, because they never appear at the top level and have no HTTP status (D-028).
- `GlobalErrorHandler` (`@RestControllerAdvice`) maps both enums to an HTTP status through a single table, which a test keeps complete. It also maps:
  - JSON parsing errors → `MALFORMED_REQUEST`
  - a body over 1 MB → `400 BODY_TOO_LARGE`, raised by `RequestBodyLimit` (a `RequestBodyAdvice`) before Jackson parses (D-067)
  - Spring's 404, 405 and 415 → `ENDPOINT_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, with fixed messages that never echo the path or method (D-068)
  - anything unexpected → `500 INTERNAL_ERROR`, with the stack trace logged only (D-069)

  Other Spring MVC exceptions that carry their own 4xx status are rethrown. Through the real container they are forwarded to `/error`.
- `ApiErrorController` answers `/error` (replacing Boot's `BasicErrorController`) with the standard body, mapping the forwarded status: none or 404 → `ENDPOINT_NOT_FOUND`, 405 → `METHOD_NOT_ALLOWED`, 415 → `UNSUPPORTED_MEDIA_TYPE`, 501 and 505 → `400 REQUEST_REJECTED` (caused by the client), other 5xx → `INTERNAL_ERROR`, any other 4xx → `400 REQUEST_REJECTED`. D-069 lists the Spring MVC exceptions the API cannot raise, with reasons. Multipart parsing is off, so a multipart body gets 415.
- `ContainerErrorReportValve` replaces Tomcat's HTML error page for requests the container rejects before Spring runs (400, 404, 5xx; 501 and 505 become `400 REQUEST_REJECTED`). `WebConfig` installs it from a host `LifecycleListener` on `BEFORE_START`, after Boot has added its own valve (D-070). It is the one Tomcat-specific class.
- Jackson is configured to reject wrong JSON types instead of converting them (D-030). Unknown fields are rejected by default, and the run endpoints' request types opt out with `@JsonIgnoreProperties(ignoreUnknown = true)` (D-038). Repeated fields are rejected everywhere (D-048).
- The `Accept` header is ignored, except by Actuator, and every response is JSON, so an error body can always be written (D-047).
- Controllers never build error responses themselves.

## 7. Observability
- NFR-14: one structured log line per step transition from the application layer, using SLF4J with key-value fields: `event=step_transition runId=… stepId=… workerId=… attemptNumber=… from=… to=…`. The lines of one run are written under its lock, in the order its changes were applied (D-061). A T5 line (`from=pending to=blocked`) has `workerId=` empty and `attemptNumber=0`, and comes right after the `in_progress → failed` line that caused it, in walk order (D-062).
- An unexpected exception is logged as `event=unexpected_error method=… path=…` with the stack trace; the path is escaped by `application/LogValues`, shared with `TransitionLog` (D-045, D-068).
- NFR-15: Spring Actuator health endpoint.
- NFR-16 (optional): Micrometer counters `scheduler.claims` (steps, not requests), `scheduler.completions{result}`, `scheduler.retries`, `scheduler.steps.failed`, `scheduler.steps.blocked`, held by `application/RunMetrics`. `RunService` records them after `changeRun` returns, outside the run lock, so a rejected change counts nothing. `/actuator/metrics` is not exposed (D-071).

## 8. Production evolution (answers to the follow-up questions)
The target: N stateless instances over one PostgreSQL database. Only the storage adapters and the deployment change; `domain` and `application` stay as they are. The README's "Scaling in production" section summarises this section concern by concern.

```mermaid
flowchart LR
    W["Workers and clients"] --> LB[Load balancer]
    subgraph Svc["N stateless instances"]
        I1[instance 1]
        I2[instance 2]
        I3[instance N]
    end
    LB --> Svc
    Svc -->|"one transaction per change,<br/>row lock on the run (8.1)"| DB[("PostgreSQL<br/>runs, steps, step_attempt, outbox")]
    R["Lease reaper (8.2)"] --> DB
    DB -->|"transactional outbox (8.3)"| K[["Kafka"]]
```

### 8.1 Safe claiming across multiple app instances
In-memory state and per-process locks stop working with more than one instance: each instance has its own copy of the run and its locks only coordinate its own threads, so two workers routed to different instances could claim the same step, and idempotent start could create two runs.

The fix is to move state and coordination into one shared store: PostgreSQL behind the same repository interfaces. The domain and application code do not change: the PostgreSQL adapter's `read` and `update` open a transaction where the in-memory one takes a `ReentrantLock` (D-072). A run is loaded with `Run.restore` and saved from `Run.snapshot()`; a test-only store that keeps nothing but snapshots already runs `RunService` unchanged (T-115).

```sql
CREATE TABLE workflow_definition (workflow_name TEXT PRIMARY KEY, definition JSONB NOT NULL, created_at TIMESTAMPTZ NOT NULL);
CREATE TABLE workflow_run (
  run_id TEXT PRIMARY KEY, workflow_name TEXT NOT NULL, request_id TEXT NOT NULL,
  definition JSONB NOT NULL, version BIGINT NOT NULL DEFAULT 0, created_at TIMESTAMPTZ NOT NULL,
  UNIQUE (workflow_name, request_id));
CREATE TABLE step_state (
  run_id TEXT REFERENCES workflow_run, step_id TEXT, priority INT NOT NULL, status TEXT NOT NULL,
  attempt_count INT NOT NULL, last_worker_id TEXT, unmet_dependencies INT NOT NULL,
  lease_expires_at TIMESTAMPTZ, PRIMARY KEY (run_id, step_id));
CREATE INDEX ready_step ON step_state (run_id, priority DESC, step_id)
  WHERE status = 'pending' AND unmet_dependencies = 0;
```

- **Lock per run → row lock:** `BEGIN; SELECT … FROM workflow_run WHERE run_id = ? FOR UPDATE;` load the steps into `Run.restore`, run the same domain method, write the changed rows from `Run.snapshot()` (status, attempt count, worker, and `unmet_dependencies`, which the adapter recomputes for the index), call `afterSave`, `COMMIT`. All instances serialize on the run row. Skip mode is `FOR UPDATE SKIP LOCKED`: no row means busy or unknown.
  - The definition is stored as JSON and rebuilt through `DefinitionValidator`, never with the record constructor, because `Run.restore` trusts it to be valid (D-042) and checks only the step states against it.
  - `afterSave` (the `step_transition` log lines, D-061) runs before `COMMIT`, while the row is still locked, so a run's lines stay in order across instances. If the commit then fails, the lines describe a change that was not stored; they are diagnostics, not the record of truth.
- **Run ids → database sequence:** the in-process counter (D-015) would hand out the same `run-N` on two instances, or again after a restart.
- **Idempotent start → unique constraint:** `INSERT … ON CONFLICT (workflow_name, request_id) DO NOTHING RETURNING run_id`; if nothing returns, read the existing run.
- **Ready set → partial index (D-054):** `unmet_dependencies` is updated in the same transaction as the status change, and the `ready_step` index is the ready set. `priority` is copied into `step_state` from the definition for this index.
- **Claim from any run → a query (D-058):** Dispatch keeps its own table, `run_turn (run_id PRIMARY KEY, last_served_at TIMESTAMPTZ)`. The next run is
  `SELECT r.run_id FROM workflow_run r LEFT JOIN run_turn t USING (run_id) WHERE EXISTS (SELECT 1 FROM step_state s WHERE s.run_id = r.run_id AND s.status = 'pending' AND s.unmet_dependencies = 0) ORDER BY t.last_served_at NULLS FIRST, r.run_id LIMIT 1 FOR UPDATE OF r SKIP LOCKED`,
  then the claim within that run in the same transaction, and an upsert of `run_turn`. Dispatch only reads the Run platform's tables (D-056). `SKIP LOCKED` is the `tryLock` of the in-memory version. If the platforms later get separate databases, Dispatch keeps its own list of ready runs from the Run platform's "step became runnable" and "run has no runnable steps" events.
- **One very busy run:** claim its step rows directly with `… WHERE run_id = ? AND status = 'pending' AND unmet_dependencies = 0 ORDER BY priority DESC, step_id LIMIT ? FOR UPDATE SKIP LOCKED`, so workers on the same run stop waiting for each other. Dependents' counts are then updated with row updates in the completing transaction.
- **Optimistic alternative:** the adapter remembers the `version` it loaded, and writes `UPDATE workflow_run SET version = ? WHERE run_id = ? AND version = ?` with the run's new version and the loaded one, retrying on conflict (D-060). Fewer locks held, but busy runs would retry a lot; the per-run row lock is simpler here.
- Not recommended: sticky routing (loses state on instance death) or a Redis lock in front of in-memory state (still loses state on crash, two systems to run).

### 8.2 Persisting state and recovering after a crash
With PostgreSQL, state survives restarts because every change commits in a transaction. The remaining gap is a worker that crashes holding a claim:
- Each claim sets `lease_expires_at = now() + lease`. A scheduled job (or the claim query itself) resets expired `in_progress` steps.
- An expired lease counts as a failed attempt, so a step that keeps crashing workers eventually becomes `failed` instead of looping forever.
- Workers send heartbeats that extend the lease of a long step, so the lease itself can stay short and a crash is noticed quickly.
- **The `attemptNumber` check is a fencing token.** A slow worker that returns after its lease expired and the step was re-claimed sends an old `attemptNumber` and is rejected with `ATTEMPT_MISMATCH`. The exercise's own rule already provides the key safety mechanism.

### 8.3 Observability, audit history and replay
- Add a `step_attempt` table, written in the same transaction as each transition: `(run_id, step_id, attempt_number, worker_id, claimed_at, completed_at, result)`. This is the audit history.
- Optionally make it an append-only event log (`RunStarted`, `StepClaimed`, `StepCompleted`, `StepBlocked`). Current state can be rebuilt by replaying events through the same domain methods, which also makes bugs reproducible.
- Publish those events through a transactional outbox: written in the same transaction as the change, sent to Kafka afterwards. An event is then never lost, and never sent for a change that was rolled back.
- Metrics: claim latency, queue depth (runnable steps), ready runs, time from a step becoming runnable to being claimed (the direct measure of idle workers), age of the oldest `in_progress` claim, retry rate, failed and blocked counts.
- `runId` and `stepId` go into the logging MDC, and trace ids are carried from worker requests, so every line for a run can be followed.

### 8.4 Timeouts, stuck steps and manual retries
- Timeouts: the lease mechanism in 8.2, with an optional per-step `timeoutSeconds` in the definition.
- Stuck steps: an admin endpoint lists `in_progress` steps older than a threshold.
- Manual retry: an admin operation that moves a `failed` step back to `pending` with extra attempts, and un-blocks its dependents (reverse of T5). Each un-blocked step gets `unmetDependencies` recounted from its dependencies' statuses and joins the ready set if that is 0. Recorded in the audit log.
- Retry backoff: a `not_before` time on a step with retries left. It joins the ready set only once that time has passed, moved there by a scheduled job. This replaces the immediate retry of D-010.
- Idempotent completions (D-019): accept a repeated completion with the same worker, attempt and result as a no-op `200`.

### 8.5 Updating a definition: versioning (D-005, D-043)
Not built. Definitions are immutable, so a run keeps the one it started with. To allow updates:
- **Storage:** the key becomes `(workflow_name, version)`. Versions are never changed or deleted while a run refers to them.
- **Register:** the same content as the latest version returns it with `200`, so a retry after a lost reply is safe. Changed content creates the next version with `201`. A unique constraint on `(workflow_name, version)` settles simultaneous updates, and the loser retries.
- **Avoiding silent replacement:** the client sends the version it expects to replace, and a mismatch is a `409`. Otherwise two teams using one name would overwrite each other unnoticed.
- **Runs:** a new run uses the latest version and records it. The idempotency key stays `(workflowName, requestId)`, so a repeated request returns the original run on its original version, even after an update.
- **Read:** `GET /workflows/{name}` returns the latest version, and `GET /workflows/{name}/versions/{n}` a specific one.

Rejected: updating in place and blocking updates while a run is active. Runs keep their own definition, so it protects nothing. One stuck run (D-018) would block updates forever, a busy workflow may never have a quiet moment, and the check would need a lock across every run of the workflow, against NFR-2.

### 8.6 Workers that wait instead of polling (D-058)
A claim from any run means no worker waits while any run has work. When nothing is runnable, workers still poll and get `[]`.
- Long polling: `POST /claims` takes an optional wait, for example 20 seconds. The request waits on a condition that `DispatchService` signals when the Run platform reports that a step became runnable, and returns as soon as it can claim something, or `[]` when the wait runs out.
- With PostgreSQL, the signal is `LISTEN`/`NOTIFY` sent when a step becomes runnable. At larger scale, runnable steps are pushed to a message queue and workers consume from it.
- This removes empty polls and shortens the time between a step becoming runnable and a worker starting it, on every link of the critical path.
