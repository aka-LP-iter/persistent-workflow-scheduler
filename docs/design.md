# Design

## 1. Shape of the system
A single Spring Boot HTTP service (D-001). Workers are HTTP clients that poll `claims` and post `completions`. State lives in memory (D-002).

```
HTTP ──▶ api (controllers, DTOs, error handler)
           │
           ▼
        application (WorkflowService, RunService: locking + repository calls)
           │
           ▼
        domain (WorkflowDefinition, DefinitionValidator, Run, StepState, ClaimSelector)
           ▲
           │ implements ports
        persistence (InMemoryWorkflowDefinitionRepository, InMemoryRunRepository)
```

Dependencies point inward. `domain` has no Spring imports, enforced by an ArchUnit test (NFR-17).

## 2. Main types (domain)
| Type | Kind | Responsibility |
|---|---|---|
| `StepDefinition` | record | `stepId`, `priority`, `maxAttempts`, `Set<String> dependencies` |
| `WorkflowDefinitionDraft`, `StepDefinitionDraft` | records | unvalidated input with nullable fields; the api maps its request to these (D-034) |
| `WorkflowDefinition` | record | name + ordered steps; built only through the validator, so it is always valid; enforced by an ArchUnit rule (D-042) |
| `CycleDetector` | class | Kahn's algorithm, called by the validator (D-042) |
| `DefinitionValidator` | class | turns a `WorkflowDefinitionDraft` into a `WorkflowDefinition`; collects every validation error (spec §4.1), detects cycles |
| `StepStatus`, `RunStatus` | enums | the statuses in state-machine.md |
| `StepState` | class (mutable inside the aggregate only) | status, `attemptCount`, `lastWorkerId` |
| `Run` | aggregate | `runId`, `workflowName`, `requestId`, definition snapshot, `Map<String, StepState>`, `version`; methods `claim(workerId, maxCount)`, `complete(stepId, workerId, attemptNumber, result)`, `status()`, `summary()` |
| `ClaimSelector` | class | picks runnable steps in priority order (kept separate from `Run` so the ordering rule has one home) |
| `DomainException` + `ErrorCode` | exception + enum | every rule violation; `api` maps codes to HTTP status |
| `WorkflowDefinitionRepository`, `RunRepository` | interfaces (ports) | storage, implemented in `persistence` |

The `Run` precomputes a reverse dependency map (step → its dependents) at creation, for blocking propagation.

## 3. Storage (D-002)
- `InMemoryWorkflowDefinitionRepository`: `ConcurrentHashMap<String, WorkflowDefinition>`; `putIfAbsent` makes duplicate registration atomic.
- `InMemoryRunRepository`:
  - `ConcurrentHashMap<String, Run>` by `runId`
  - `ConcurrentHashMap<IdempotencyKey, String>` mapping `(workflowName, requestId)` → `runId`
  - Start run uses `computeIfAbsent` on the idempotency map so two simultaneous starts create exactly one run (NFR-3).
- Each `Run` keeps the definition it started with as its snapshot. The repository stores the `Run` itself, not a copy, so it is only used under its lock (D-051). Nothing outside the aggregate holds references to its `StepState`s.

## 4. Concurrency (D-003)
- `RunLocks`: `ConcurrentHashMap<String, ReentrantLock>`, one lock per `runId`, created when the run starts (D-044).
- `RunService.withRunLock(runId, fn)` is the only way to reach a run: look up the lock (none → `404 RUN_NOT_FOUND`) → lock → `repository.findById` → `fn` → unlock (in `finally`). It does not save.
- Claim and complete go through one method built on `withRunLock`, which also calls `repository.save` before unlocking (D-051). It is the only way to change a run.
- Claims on different runs never share a lock (NFR-2).
- Reads (`summary`) also take the lock, so they never see a half-applied claim or cascade. Contention is per run and operations are microseconds, so this is cheap and keeps reasoning simple.
- Why not `synchronized` on the `Run` object: a lock keyed by id maps one-to-one onto a database row lock later (§8).

## 5. Key algorithms
**Validation and cycle detection** (NFR-8)
1. Check names, ids, allowed characters (D-037), duplicates, `maxAttempts`, `priority` present (D-029), limits, unknown and self dependencies. Collect all errors, in the order and format of D-031 and D-046. Messages do not repeat client values (D-046). Keep the first 100 and count the rest (D-040).
2. Unless there are duplicate step ids (D-031), `CycleDetector` runs: cycle detection with Kahn's algorithm over known, non-self edges: repeatedly remove steps with zero unmet dependencies. If any remain, the remaining steps are in or behind a cycle → `DEPENDENCY_CYCLE` (message lists the remaining step ids). O(V + E).

**Claim**
1. If the run is not `running` → return empty list (D-007).
2. Candidates = steps that are `pending` with all dependencies `succeeded`.
3. Sort by priority desc, stepId asc; take the first `maxCount`.
4. Apply T1 to each. Return `(stepId, attemptNumber)` in the same order.
Cost O(V log V + E) per claim, fine at 1,000 steps (NFR-9).

**Complete**
1. Checks in the D-017 order.
2. Apply T2, T3 or T4.
3. On T4, breadth-first walk of the reverse dependency map; every `pending` dependent becomes `blocked` (T5). Each step is visited once.

## 6. Error handling (D-008)
- Domain and application code throw `DomainException(ErrorCode, message, details)`. Each detail is an `ErrorDetail(DetailCode, message, field)`.
- `domain/ErrorCode` holds top-level business codes only. HTTP-level codes such as `METHOD_NOT_ALLOWED` are in `api/ApiErrorCode` (D-041). Validation problem codes (spec §4.1) are a separate `DetailCode` enum, because they never appear at the top level and have no HTTP status (D-028).
- `GlobalErrorHandler` (`@RestControllerAdvice`) maps both enums to an HTTP status through a single table, which a test keeps complete. It also maps:
  - JSON parsing errors → `MALFORMED_REQUEST`
  - Spring's 404, 405 and 415 → `ENDPOINT_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`
  - anything unexpected → `500 INTERNAL_ERROR`, with the stack trace logged only (D-027)

  Other Spring MVC exceptions that carry their own 4xx status are rethrown, so they keep that status.
- Jackson is configured to reject wrong JSON types instead of converting them (D-030). Unknown fields are rejected by default, and the run endpoints' request types opt out with `@JsonIgnoreProperties(ignoreUnknown = true)` (D-038). Repeated fields are rejected everywhere (D-048).
- The `Accept` header is ignored, except by Actuator, and every response is JSON, so an error body can always be written (D-047).
- Controllers never build error responses themselves.

## 7. Observability
- NFR-14: one structured log line per step transition from the application layer, using SLF4J with key-value fields: `event=step_transition runId=… stepId=… workerId=… attemptNumber=… from=… to=…`.
- NFR-15: Spring Actuator health endpoint.
- NFR-16 (optional): Micrometer counters `scheduler.claims`, `scheduler.completions{result}`, `scheduler.retries`, `scheduler.steps.failed`, `scheduler.steps.blocked`.

## 8. Production evolution (answers to the follow-up questions)
### 8.1 Safe claiming across multiple app instances
In-memory state and per-process locks stop working with more than one instance: each instance has its own copy of the run and its locks only coordinate its own threads, so two workers routed to different instances could claim the same step, and idempotent start could create two runs.

The fix is to move state and coordination into one shared store: PostgreSQL behind the same repository interfaces. The domain code does not change. In the application layer, `RunService.withRunLock` changes from an in-process lock to a database transaction (D-044).

```sql
CREATE TABLE workflow_definition (workflow_name TEXT PRIMARY KEY, definition JSONB NOT NULL, created_at TIMESTAMPTZ NOT NULL);
CREATE TABLE workflow_run (
  run_id TEXT PRIMARY KEY, workflow_name TEXT NOT NULL, request_id TEXT NOT NULL,
  definition JSONB NOT NULL, version BIGINT NOT NULL DEFAULT 0, created_at TIMESTAMPTZ NOT NULL,
  UNIQUE (workflow_name, request_id));
CREATE TABLE step_state (
  run_id TEXT REFERENCES workflow_run, step_id TEXT, status TEXT NOT NULL,
  attempt_count INT NOT NULL, last_worker_id TEXT, lease_expires_at TIMESTAMPTZ,
  PRIMARY KEY (run_id, step_id));
```

- **Lock per run → row lock:** `BEGIN; SELECT … FROM workflow_run WHERE run_id = ? FOR UPDATE;` load steps, run the same domain method, update the changed rows, `COMMIT`. All instances serialize on the run row.
- **Run ids → database sequence:** the in-process counter (D-015) would hand out the same `run-N` on two instances, or again after a restart.
- **Idempotent start → unique constraint:** `INSERT … ON CONFLICT (workflow_name, request_id) DO NOTHING RETURNING run_id`; if nothing returns, read the existing run.
- **Scaling beyond one run:** if workers pull across all runs, claim step rows directly with `FOR UPDATE SKIP LOCKED` so workers skip rows others are claiming instead of waiting.
- **Optimistic alternative:** `UPDATE workflow_run SET version = version + 1 WHERE run_id = ? AND version = ?` and retry on conflict. Fewer locks held, but busy runs would retry a lot; the per-run row lock is simpler here.
- Not recommended: sticky routing (loses state on instance death) or a Redis lock in front of in-memory state (still loses state on crash, two systems to run).

### 8.2 Persisting state and recovering after a crash
With PostgreSQL, state survives restarts because every change commits in a transaction. The remaining gap is a worker that crashes holding a claim:
- Each claim sets `lease_expires_at = now() + lease`. A scheduled job (or the claim query itself) resets expired `in_progress` steps.
- An expired lease counts as a failed attempt, so a step that keeps crashing workers eventually becomes `failed` instead of looping forever.
- **The `attemptNumber` check is a fencing token.** A slow worker that returns after its lease expired and the step was re-claimed sends an old `attemptNumber` and is rejected with `ATTEMPT_MISMATCH`. The exercise's own rule already provides the key safety mechanism.

### 8.3 Observability, audit history and replay
- Add a `step_attempt` table, written in the same transaction as each transition: `(run_id, step_id, attempt_number, worker_id, claimed_at, completed_at, result)`. This is the audit history.
- Optionally make it an append-only event log (`RunStarted`, `StepClaimed`, `StepCompleted`, `StepBlocked`). Current state can be rebuilt by replaying events through the same domain methods, which also makes bugs reproducible.
- Metrics: claim latency, queue depth (runnable steps), retry rate, time in `in_progress`, failed and blocked counts. Trace ids carried from worker requests through logs.

### 8.4 Timeouts, stuck steps and manual retries
- Timeouts: the lease mechanism in 8.2, with an optional per-step `timeoutSeconds` in the definition.
- Stuck steps: an admin endpoint lists `in_progress` steps older than a threshold.
- Manual retry: an admin operation that moves a `failed` step back to `pending` with extra attempts, and un-blocks its dependents (reverse of T5). Recorded in the audit log.
- Idempotent completions (D-019): accept a repeated completion with the same worker, attempt and result as a no-op `200`.

### 8.5 Updating a definition: versioning (D-005, D-043)
Not built. Definitions are immutable, so a run keeps the one it started with. To allow updates:
- **Storage:** the key becomes `(workflow_name, version)`. Versions are never changed or deleted while a run refers to them.
- **Register:** the same content as the latest version returns it with `200`, so a retry after a lost reply is safe. Changed content creates the next version with `201`. A unique constraint on `(workflow_name, version)` settles simultaneous updates, and the loser retries.
- **Avoiding silent replacement:** the client sends the version it expects to replace, and a mismatch is a `409`. Otherwise two teams using one name would overwrite each other unnoticed.
- **Runs:** a new run uses the latest version and records it. The idempotency key stays `(workflowName, requestId)`, so a repeated request returns the original run on its original version, even after an update.
- **Read:** `GET /workflows/{name}` returns the latest version, and `GET /workflows/{name}/versions/{n}` a specific one.

Rejected: updating in place and blocking updates while a run is active. Runs keep their own definition, so it protects nothing. One stuck run (D-018) would block updates forever, a busy workflow may never have a quiet moment, and the check would need a lock across every run of the workflow, against NFR-2.
