# Specification: Persistent Workflow Scheduler

Source: the take-home exercise, kept word for word in `assessment.md`. **The assessment is the master set of requirements (D-053):** this file restates it precisely and resolves its ambiguities, but never contradicts it. A rule with no decision ID restates the assessment. A rule with a decision ID (D-xxx, in `decisions.md`) is our own choice where the assessment is silent, and each one is listed in `tradeoffs.md`, "Beyond the exercise".

## 1. Glossary
Use these terms in code and docs.

| Term | Meaning |
|---|---|
| **Workflow definition** | A named set of steps and the dependencies between them. Registered once. |
| **Draft** | A workflow definition as the client sent it, not yet validated. The validator turns a valid draft into a workflow definition. |
| **Step definition** | One step in a definition: `stepId`, `priority`, `maxAttempts`, `dependencies`. |
| **Run** | One execution of a workflow definition, started by a client with a `requestId`. Holds a snapshot of the definition it started with. |
| **Step state** | The live state of one step inside one run: status, attempt count, last worker. |
| **Worker** | An external process, identified by `workerId`, that claims steps and reports results. |
| **Claim** | A worker taking a runnable step. Marks it `in_progress` and starts a new attempt. |
| **Attempt** | One try at running a step. Numbered from 1. `maxAttempts` includes the first attempt. |
| **Runnable** | A step that is `pending` and whose dependencies have all `succeeded`. |
| **Unmet dependencies** | For one step in one run, how many of its distinct dependencies have not `succeeded` yet (D-054). |
| **Ready set** | A run's runnable steps, kept in claim order (D-054). |
| **Ready run** | A run with at least one runnable step (D-058). |
| **Blocked** | A step that can never run because a dependency `failed` or is `blocked`. |
| **Completion** | A worker reporting the result (`success` or `fail`) of the attempt it claimed. |

## 2. Operations and API
All requests and responses are JSON. The `Accept` header is ignored, except by `/actuator/health` (D-047). Error body for every error (D-008):
```json
{ "code": "ERROR_CODE", "message": "Human readable message", "details": [ { "code": "...", "message": "...", "field": "..." } ] }
```
`details` is present only for definition validation, where errors are returned together (first 100, D-040).

Only `POST /workflows` rejects unknown fields. Other endpoints ignore them, and an id in the URL wins over one in the body (D-038). A field repeated within one JSON object is rejected on every endpoint (D-048).

### 2.1 Register workflow definition: `POST /workflows`
Request:
```json
{
  "workflowName": "model-publish",
  "steps": [
    { "stepId": "load-model", "priority": 10, "maxAttempts": 1, "dependencies": [] }
  ]
}
```
- `priority`: any integer, negative allowed (D-013). Higher runs first. Required: missing or `null` is `PRIORITY_REQUIRED`, with no default (D-029). It only orders steps that are runnable at the same time; dependencies alone guarantee correct sequencing.
- `workflowName`, `stepId`: ASCII letters, digits, `.`, `-`, `_`, and spaces between other characters. Not exactly `.` or `..`. Never trimmed or changed (D-037).
- `dependencies`: list of `stepId`s. Duplicate entries are treated as one (D-014). Missing or null means none.

Responses (D-024):
- `201 Created`: the stored definition (steps in request order; dependencies de-duplicated, in order of first occurrence, D-034), with a URL-encoded `Location: /workflows/{workflowName}` header (D-033, D-037).
- `400`: validation failed. `code` = `INVALID_WORKFLOW_DEFINITION`, `details` lists the problems found, at most 100, and `message` states the total (section 4.1, D-040).
- `409 WORKFLOW_ALREADY_EXISTS`: a definition with this name exists (D-005).

### 2.2 Start run: `POST /workflows/{workflowName}/runs`
Request: `{ "requestId": "req-1001" }`

Behaviour:
- Idempotent by the pair `(workflowName, requestId)` (D-006). Repeating the same pair returns the existing run, whatever its status. The `requestId` is compared exactly as sent, never trimmed (D-052).
- A new run gets the next sequential id: `run-1`, `run-2`, ... (D-015). All its steps start `pending`.

Responses:
- `201 Created` for a new run, `200 OK` for an idempotent repeat. Body: `{ "runId": "run-1", "workflowName": "model-publish", "runStatus": "running" }`. The `201` also carries `Location: /runs/{runId}` (D-050).
- Errors, in this order; the first failure wins (D-049):
  1. `404 WORKFLOW_NOT_FOUND`.
  2. `400 REQUEST_ID_REQUIRED`: blank or missing `requestId`.
  3. `400 ID_TOO_LONG`: over 128 characters (D-045).

### 2.3 Claim runnable steps: `POST /runs/{runId}/claims`
Request: `{ "workerId": "worker-a", "maxCount": 2 }`

Behaviour:
- Returns up to `maxCount` runnable steps, ordered by `priority` descending, then `stepId` ascending (lexicographic, `String.compareTo`).
- Each claimed step becomes `in_progress`, its `attemptCount` increases by 1, and `lastWorkerId` becomes `workerId` (D-011, D-012).
- Atomic per run: concurrent claims never return the same step (D-003).
- Returns fewer than `maxCount` (possibly none) when fewer are runnable.
- On a run that has finished (`succeeded` or `failed`): `200` with `[]` (D-007).

Responses:
- `200 OK`: `[ { "stepId": "load-model", "attemptNumber": 1 } ]`
- Errors, in this order; the first failure wins (D-059):
  1. `404 RUN_NOT_FOUND`.
  2. `400 WORKER_ID_REQUIRED`: blank or missing `workerId`.
  3. `400 ID_TOO_LONG`: `workerId` over 128 characters (D-045).
  4. `400 INVALID_MAX_COUNT`: `maxCount` missing or < 1, no upper limit (D-039).

### 2.4 Complete step attempt: `POST /runs/{runId}/steps/{stepId}/completions`
Request: `{ "workerId": "worker-a", "attemptNumber": 1, "result": "success" }`

Checks, in this order; the first failure wins (D-017):
1. Run exists → else `404 RUN_NOT_FOUND`.
2. Input valid → `400 WORKER_ID_REQUIRED`, `400 ID_TOO_LONG` (D-045), `400 INVALID_ATTEMPT_NUMBER` (missing or < 1), `400 INVALID_RESULT` (not `success` or `fail`).
3. Step exists in the run → else `404 STEP_NOT_FOUND`.
4. Step is `in_progress` → else `409 STEP_NOT_IN_PROGRESS`.
5. `workerId` matches the claiming worker → else `409 WORKER_MISMATCH`.
6. `attemptNumber` matches the current attempt → else `409 ATTEMPT_MISMATCH`.

Effects:
- `success` → step `succeeded`.
- `fail` with attempts remaining (`attemptCount < maxAttempts`) → step back to `pending`, immediately claimable (D-010).
- `fail` with no attempts remaining → step `failed`; all steps that depend on it, directly or transitively, become `blocked` at once (D-016).
- A repeated completion of an attempt already completed gets `409 STEP_NOT_IN_PROGRESS` (D-019).

Response (D-023): `200 OK`
```json
{ "runId": "run-1", "stepId": "load-model", "stepStatus": "succeeded", "attemptCount": 1, "runStatus": "running" }
```

### 2.5 Get run summary: `GET /runs/{runId}`
Response `200 OK`:
```json
{
  "runId": "run-1",
  "workflowName": "model-publish",
  "runStatus": "running",
  "steps": [
    { "stepId": "load-model", "status": "succeeded", "attemptCount": 1, "lastWorkerId": "worker-a" }
  ]
}
```
- Steps sorted by `stepId` ascending.
- `lastWorkerId` is `null` until the step is first claimed.
- `404 RUN_NOT_FOUND`.

### 2.6 Health: `GET /actuator/health` (Spring Actuator)

### 2.7 Get workflow definition: `GET /workflows/{workflowName}` (D-033)
- `200 OK`: the stored definition, same body as the `201` in section 2.1.
- `404 WORKFLOW_NOT_FOUND`.

### 2.8 Claim from any run: `POST /claims` (D-058)
Request: `{ "workerId": "worker-a", "maxCount": 2 }`

Behaviour:
- Returns up to `maxCount` runnable steps from any runs. Ready runs take turns, one step per turn (R-8). Steps from one run come in claim order (R-3).
- Each claimed step changes exactly as in section 2.3.
- Returns `[]` when no run has a runnable step at that moment. A run that another operation holds at that moment is skipped, not waited for.
- A `runId` in the body is ignored, like any unknown field (D-038). To claim from one run, use section 2.3.

Responses:
- `200 OK`: `[ { "runId": "run-1", "stepId": "load-model", "attemptNumber": 1 } ]`
- `400 WORKER_ID_REQUIRED`, `400 ID_TOO_LONG`, `400 INVALID_MAX_COUNT`, as in section 2.3. Never `404`.

## 3. Scheduling rules
- R-1: A step is runnable only when it is `pending` and all its dependencies have `succeeded`.
- R-2: If a dependency becomes `failed` or `blocked`, the dependent step becomes `blocked`. This propagates transitively.
- R-3: Claim order is `priority` descending, then `stepId` ascending.
- R-4: `maxAttempts` includes the first attempt.
- R-5: `maxCount` must be at least 1.
- R-6: Claiming is atomic from the scheduler's point of view.
- R-7: Run status (D-004):
  - `succeeded` when every step is `succeeded`;
  - `failed` when no step is `pending` or `in_progress` and at least one is `failed` or `blocked`;
  - otherwise `running`.
- R-8: Claim from any run: ready runs take turns, one step per turn, least recently served first; a run never served comes first. Ties go by `runId` compared as text, so `run-10` comes before `run-2` (D-064). Priority orders steps within a run only (D-058).

## 4. Validation
### 4.1 Workflow definition (all errors collected into `details`)
| Code | Condition |
|---|---|
| `WORKFLOW_NAME_REQUIRED` | `workflowName` missing or blank |
| `INVALID_CHARACTER` | `workflowName` or a `stepId` breaks the character rule in section 2.1 (D-037) |
| `EMPTY_STEPS` | `steps` missing or empty (D-009) |
| `STEP_ID_REQUIRED` | a step's `stepId` missing or blank |
| `DUPLICATE_STEP_ID` | two steps share a `stepId` |
| `INVALID_MAX_ATTEMPTS` | `maxAttempts` missing or <= 0 |
| `PRIORITY_REQUIRED` | a step's `priority` missing or `null` (D-029) |
| `UNKNOWN_DEPENDENCY` | a dependency names a step not in the definition, or is `null` or blank (D-031) |
| `SELF_DEPENDENCY` | a step lists itself as a dependency |
| `DEPENDENCY_CYCLE` | the graph has a cycle (self-dependencies are reported only as `SELF_DEPENDENCY`, unknown dependencies are ignored for cycle detection) |
| `LIMIT_EXCEEDED` | a size limit from D-039 is exceeded |

How problems are reported (D-031, D-046):
- A `null` element in `steps` is treated as an empty step.
- One detail per violation. The same bad dependency repeated within one step is reported once, at its first position.
- `field` is an indexed path, e.g. `steps[2].maxAttempts` or `steps[2].dependencies[0]`. It is omitted for `DEPENDENCY_CYCLE`.
- Order: workflow-level problems (`workflowName`, then `steps`), then each step in request order, then the cycle.
- Order within a step: `stepId`, `priority`, `maxAttempts`, `dependencies`. For one value: required, else character then length, then duplicate. For `dependencies`: the limit, then entries by position.
- `DUPLICATE_STEP_ID` is reported on the second and each later occurrence, not on the first.
- A dependency on a step whose id has a bad character or is too long is not also `UNKNOWN_DEPENDENCY`.
- Messages never repeat a client value; `field` locates the problem. Only the `DEPENDENCY_CYCLE` message lists step ids, each once.
- Exceeding a limit does not stop the other checks.
- At most 100 details are returned. `message` states the total (D-040).
- Cycle detection is skipped when there is any `DUPLICATE_STEP_ID`.

### 4.2 Run and execution operations
| Code | HTTP | Condition |
|---|---|---|
| `WORKFLOW_NOT_FOUND` | 404 | unknown `workflowName` |
| `RUN_NOT_FOUND` | 404 | unknown `runId` |
| `STEP_NOT_FOUND` | 404 | `stepId` not in the run |
| `REQUEST_ID_REQUIRED` | 400 | blank `requestId` |
| `WORKER_ID_REQUIRED` | 400 | blank `workerId` |
| `ID_TOO_LONG` | 400 | `requestId` or `workerId` over 128 characters (D-045) |
| `INVALID_MAX_COUNT` | 400 | `maxCount` missing or < 1 (D-039) |
| `INVALID_ATTEMPT_NUMBER` | 400 | `attemptNumber` missing or < 1 |
| `INVALID_RESULT` | 400 | `result` not `success` or `fail` |
| `STEP_NOT_IN_PROGRESS` | 409 | completing a step that is not `in_progress` |
| `WORKER_MISMATCH` | 409 | completing with a different `workerId` |
| `ATTEMPT_MISMATCH` | 409 | completing with a different `attemptNumber` |
| `MALFORMED_REQUEST` | 400 | body is not valid JSON, has wrong types, has a repeated field (D-048), or has an unknown field in `POST /workflows` (D-038). Values are never converted between types (D-030) |
| `BODY_TOO_LARGE` | 400 | request body over 1 MB (NFR-7, D-067) |
| `ENDPOINT_NOT_FOUND` | 404 | no endpoint for this path, or `/error` called directly; fixed message, the path is never echoed (D-068, D-069) |
| `METHOD_NOT_ALLOWED` | 405 | HTTP method not supported for this path; `Allow` header set; fixed message, the method is never echoed (D-068, D-069) |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | request body is not `application/json`, multipart included (D-069) |
| `REQUEST_REJECTED` | 400 | the request was refused before it reached the API: rejected by the servlet container (encoded `/`, `\` or NUL in the path, request line or headers over 8 KB, unknown HTTP version or `Transfer-Encoding`), or another Spring 4xx forwarded to `/error` (D-069, D-070) |
| `INTERNAL_ERROR` | 500 | unexpected server error; generic message, details only in the log (D-069) |

## 5. Non-functional requirements
**Consistency and concurrency**
- NFR-1: Claim and complete are atomic per run. No step is ever claimed by two workers at once; no update is lost.
- NFR-2: Operations on different runs never block each other. A claim from any run never waits for a run lock: it skips a run that is busy (D-058). Registering and starting runs are thread-safe.
- NFR-3: Starting a run is idempotent even under simultaneous duplicate requests: exactly one run per `(workflowName, requestId)`.
- NFR-4: NFR-1 to NFR-3 are proven by multi-threaded tests.

**Limits** (D-039; exceeding them returns 400)
- NFR-5: At most 1,000 steps per workflow and 1,000 distinct dependencies per step (D-031).
- NFR-6: IDs and names up to 128 characters. Entries in `dependencies` are not length-checked (D-031).
- NFR-7: Request body up to 1 MB (1,048,576 bytes). A larger one gets `400 BODY_TOO_LARGE`, checked before the JSON is parsed (D-067).

**Performance** (sanity targets on one local instance)
- NFR-8: Definition validation, including cycle detection, is O(steps + dependencies).
- NFR-9: Claim, complete and summary respond in under 50 ms at p99 for a workflow at the step limit. So does a claim from any run with 1,000 ready runs (D-058).

**Work distribution** (D-058)
- NFR-22: When some run has a runnable step, no other claim is running at the same time, and no other operation holds that run's lock when the claim lists or tries it, a claim from any run returns at least one step. No worker waits while work exists (D-066).
- NFR-23: No ready run starves: while a ready run waits, no other run gets two turns, unless another operation held the waiting run's lock when the claim listed the runs or tried it; such a run is left out for the rest of that claim, and goes first in the next (D-066). Guaranteed between claims from any run that do not overlap in time; overlapping claims may serve the same run more than once (D-065).

**Durability**
- NFR-10: None. State is in memory and lost on restart (D-002). README states this and the PostgreSQL path.

**API behaviour**
- NFR-11: One error body shape for every error. This covers every code in sections 2 and 4, errors answered by `/error` (D-069), and requests the servlet container rejects before Spring runs (D-070). Spring MVC errors with no code are either answered through `/error` with the standard body or listed as unreachable in D-069.
- NFR-12: Status codes as in sections 2 and 4.
- NFR-13: Deterministic responses: summary steps sorted by `stepId`, claims in priority order, sequential run ids.

**Observability**
- NFR-14: One structured log line per state change, with `runId`, `stepId`, `workerId`, `attemptNumber`, old status, new status, in the order the changes were applied to the run (D-061). A step blocked by T5 was never claimed, so its line has an empty `workerId` and `attemptNumber` 0, and follows the failure line that caused it (D-062). Control characters in client values are escaped (D-045).
- NFR-15: `/actuator/health`.
- NFR-16 (optional, cut first): Micrometer counters for claims, completions, retries, failures, blocked steps. Recorded in-process only; `/actuator/metrics` is not exposed (D-071).

**Maintainability and testability**
- NFR-17: `domain` has no Spring imports; storage behind `RunRepository` and `WorkflowDefinitionRepository`.
- NFR-18: Every row in `test-plan.md` has at least one named test, including the end-to-end acceptance scenario below.
- NFR-19: At least 90% line coverage on `domain`.

**Security**
- NFR-20: No authentication (out of scope, stated in README). All input validated; size limits guard against oversized payloads.

**Running it**
- NFR-21: `./mvnw test` and `./mvnw spring-boot:run` work on a clean machine with only JDK 21. No Docker, no external services.

## 6. Acceptance scenario (golden test, from the exercise)
Definition `model-publish`:
| stepId | priority | maxAttempts | dependencies |
|---|---|---|---|
| load-model | 10 | 1 | — |
| validate-schema | 9 | 2 | load-model |
| write-audit | 5 | 1 | load-model |
| persist-metadata | 8 | 1 | validate-schema |
| publish-event | 7 | 1 | persist-metadata, write-audit |

1. Start run `{requestId: "req-1001"}` → `{runId: "run-1", workflowName: "model-publish", runStatus: "running"}`
2. Claim `{workerId: "worker-a", maxCount: 2}` → `[load-model#1]`
3. Complete load-model, worker-a, attempt 1, success
4. Claim `{worker-a, 2}` → `[validate-schema#1, write-audit#1]`
5. Complete write-audit, worker-a, attempt 1, success
6. Complete validate-schema, worker-a, attempt 1, fail (1 of 2 attempts used → back to pending)
7. Claim `{worker-b, 2}` → `[validate-schema#2]`

Continuation (ours, to cover the rest of the lifecycle):

8. Complete validate-schema, worker-b, attempt 2, success
9. Claim `{worker-b, 2}` → `[persist-metadata#1]`; complete success
10. Claim `{worker-b, 2}` → `[publish-event#1]`; complete success
11. Summary → `runStatus: succeeded`, all steps `succeeded`, sorted by `stepId`.

Failure variant: at step 8, complete with `fail` instead → validate-schema `failed` (2 of 2 used), persist-metadata and publish-event `blocked`, and the run is `failed` because nothing is `pending` or `in_progress`.

## 7. Out of scope
Authentication, UI, durable storage, step timeouts and leases (D-018), workflow versioning, cancelling runs, manual retries, long polling and priority across runs (D-058). `design.md` covers how each would be added.
