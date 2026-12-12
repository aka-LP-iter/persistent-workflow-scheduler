# Decision log

Rules:
- Append only. Never edit or delete an entry's decision text.
- To change a decision, add a new entry and set the old one's status to `Superseded by D-xxx`.
- When adding or superseding a decision, update every doc listed under **Affects** in the same commit.
- Agents read **Active** entries only.

Format:
```
## D-xxx: Title
- Status: Active | Superseded by D-yyy
- Made in: <slice / pre-build>
- Context: why it came up
- Decision: what was decided
- Affects: docs and sections to keep in sync
```

---

## D-001: Language, framework and build
- Status: Active
- Made in: Pre-build
- Context: The exercise allows any language. A library, console app or small HTTP service is fine.
- Decision: Java 21, Spring Boot as a small HTTP service, Maven wrapper. The exact Spring Boot version is the latest stable release at slice 0, recorded in STATUS.md.
- Affects: AGENTS.md (Stack), design.md §1

## D-002: Storage is in-memory behind repository interfaces
- Status: Active
- Made in: Pre-build
- Context: Options were in-memory, embedded DB (H2/SQLite), PostgreSQL, Redis. Reviewers want lightweight setup and a clear path to a database.
- Decision: In-memory storage (`ConcurrentHashMap`) behind `WorkflowDefinitionRepository` and `RunRepository` interfaces. The `Run` aggregate carries a `version` field so optimistic locking can be added later. README and design.md describe the PostgreSQL path.
- Affects: spec.md NFR-10, design.md §3 and §8

## D-003: Atomicity through a lock per run
- Status: Active
- Made in: Pre-build
- Context: Claiming must be atomic. Operations on different runs should not block each other.
- Decision: One `ReentrantLock` per `runId`. Claim and complete run as: lock → load run → apply domain method → save → unlock. No lock is held across runs.
- Affects: design.md §4, state-machine.md §5, test-plan.md (concurrency rows)

## D-004: When a run is failed
- Status: Active
- Made in: Pre-build
- Context: The exercise does not say whether a run fails at the first failed step or when nothing more can happen.
- Decision: Run status is derived from step states. `succeeded` when all steps succeeded. `failed` when no step is `pending` or `in_progress` and at least one is `failed` or `blocked`. Otherwise `running`. Independent branches keep running after a failure.
- Affects: spec.md R-7, state-machine.md §3

## D-005: Registering an existing workflow name is rejected
- Status: Active
- Made in: Pre-build
- Context: Options were reject, overwrite, or version.
- Decision: `409 WORKFLOW_ALREADY_EXISTS`. Each run stores a snapshot of the definition it started with, so versioning can be added later without changing runs. Versioning is described as a production follow-up.
- Affects: spec.md §2.1, design.md §8

## D-006: Idempotency key for starting a run
- Status: Active
- Made in: Pre-build
- Context: The exercise says the same `workflowName` and `requestId` return the existing run.
- Decision: The key is the pair `(workflowName, requestId)`. The same `requestId` under a different workflow starts a separate run. A repeat returns the existing run whatever its status. `201` on creation, `200` on a repeat.
- Affects: spec.md §2.2, test-plan.md

## D-007: Claiming on a finished run returns an empty list
- Status: Active
- Made in: Pre-build
- Context: Considered `409` so workers know to stop polling. Decided it adds no value for claim beyond logging.
- Decision: `200` with `[]`. Workers learn run status from the summary endpoint.
- Affects: spec.md §2.3

## D-008: Error responses
- Status: Active
- Made in: Pre-build
- Decision: `400` invalid input, `404` unknown workflow, run or step, `409` wrong state, worker or attempt, or duplicate workflow. One JSON body shape `{code, message, details}`. Definition validation collects all errors into `details` instead of stopping at the first.
- Affects: spec.md §2 and §4, design.md §6

## D-009: Empty steps list is invalid
- Status: Active
- Made in: Pre-build
- Context: Not listed as invalid in the exercise.
- Decision: Reject with `EMPTY_STEPS`. A workflow with no steps is almost certainly a client mistake. Listed in the README as an added assumption.
- Affects: spec.md §4.1

## D-010: A failed attempt with retries left is immediately claimable
- Status: Active
- Made in: Pre-build
- Context: The exercise says it "becomes runnable again later". Its example shows it claimable on the very next claim.
- Decision: The step goes back to `pending` and is claimable right away, ordered by the normal rules. No backoff.
- Affects: spec.md §2.4, state-machine.md T3

## D-011: What attemptCount counts
- Status: Active
- Decision: `attemptCount` counts claims. The claim's `attemptNumber` equals the new `attemptCount`.
- Affects: spec.md §2.3, state-machine.md T1

## D-012: lastWorkerId
- Status: Active
- Decision: `null` until the first claim. Set on every claim (not on completion).
- Affects: spec.md §2.5, state-machine.md T1

## D-013: Priority range
- Status: Active
- Decision: Any `int`, negative allowed. Higher runs first.
- Affects: spec.md §2.1

## D-014: Duplicate entries in one step's dependencies
- Status: Active
- Decision: Treated as one dependency. Not an error. The stored definition shows them de-duplicated.
- Affects: spec.md §2.1, test-plan.md

## D-015: Run id format
- Status: Active
- Decision: `run-N`, sequential from 1 per process, using an `AtomicLong`.
- Affects: spec.md §2.2

## D-016: Blocking is applied immediately and transitively
- Status: Active
- Decision: When a step becomes `failed`, every step that depends on it directly or transitively and is still `pending` becomes `blocked` in the same operation. Blocked status is stored, not computed on read.
- Affects: state-machine.md T5, design.md §5

## D-017: Completion check order
- Status: Active
- Decision: run exists (404) → input valid (400) → step exists (404 `STEP_NOT_FOUND`) → step is `in_progress` (409) → worker matches (409) → attempt matches (409). First failure wins.
- Affects: spec.md §2.4

## D-018: No timeouts or leases in this version
- Status: Active
- Context: A step held by a worker that disappears stays `in_progress` forever.
- Decision: Not built. design.md §8 describes leases with expiry counted as a failed attempt, and the `attemptNumber` check acting as a fencing token.
- Affects: spec.md §7, design.md §8

## D-019: Repeated completion of the same attempt
- Status: Active
- Context: A worker may retry a completion if the response was lost.
- Decision: Follow the exercise literally: the step is no longer `in_progress`, so `409 STEP_NOT_IN_PROGRESS`. Idempotent completions are a production follow-up.
- Affects: spec.md §2.4, design.md §8

## D-020: API paths
- Status: Active
- Decision: `POST /workflows`, `POST /workflows/{workflowName}/runs`, `POST /runs/{runId}/claims`, `POST /runs/{runId}/steps/{stepId}/completions`, `GET /runs/{runId}`.
- Affects: spec.md §2

## D-021: Size limits
- Status: Active
- Decision: At most 1,000 steps per workflow, 1,000 dependencies per step, `maxCount` 1 to 100, IDs and names up to 128 characters, request body up to 1 MB. Exceeding a limit returns 400.
- Affects: spec.md NFR-5 to NFR-7, test-plan.md

## D-022: No authentication
- Status: Active
- Decision: Out of scope, stated in README.
- Affects: spec.md NFR-20

## D-023: Completion response body
- Status: Active
- Context: The exercise does not define what completion returns.
- Decision: `200` with `{runId, stepId, stepStatus, attemptCount, runStatus}` so a worker can see the outcome without a second call.
- Affects: spec.md §2.4

## D-024: Register response body
- Status: Active
- Decision: `201` with the stored definition (dependencies de-duplicated, steps in request order).
- Affects: spec.md §2.1

## D-025: Priority is required
- Status: Superseded by D-026
- Context: The exercise lists priority as a step field but does not say whether it can be omitted.
- Decision: Missing `priority` is a validation error, `PRIORITY_REQUIRED`. No silent default.
- Affects: spec.md §4.1, test-plan.md

## D-026: Missing priority defaults to 0
- Status: Superseded by D-029
- Made in: Pre-build
- Context: Reconsidered D-025. Dependencies guarantee correctness: a step never runs before the steps it needs. Priority only orders steps that are already safe to run together, and only matters when a worker claims fewer than all runnable steps. So a default can change order but never produce a wrong result.
- Decision: `priority` is optional and defaults to 0 when missing. Negative values still sort below the default. Clients set priority whenever order among parallel steps matters. Listed in the README as an assumption. This stays within the exercise's validation list.
- Affects: spec.md §2.1 and §4.1, test-plan.md T-16, slices.md (01-register, 07-readme)

## D-027: Framework-level errors use the standard error body
- Status: Active
- Made in: 00-skeleton
- Context: NFR-11 says every error uses one body shape, but spec §4.2 had no codes for an unknown path, a wrong HTTP method, an unsupported content type or an unexpected server error. Without a mapping, Spring returns its own body for these.
- Decision: Add `ENDPOINT_NOT_FOUND` (404), `METHOD_NOT_ALLOWED` (405, with an `Allow` header), `UNSUPPORTED_MEDIA_TYPE` (415) and `INTERNAL_ERROR` (500). The 500 has a generic message, and the stack trace is logged, never returned. Two exceptions: other Spring MVC exceptions that carry their own 4xx status keep that status and Spring's default body, so a client error is never reported as a 500. Errors raised outside Spring MVC, such as in a servlet filter, go to Boot's `/error` with Spring's body. The current API can't trigger either case (D-020: JSON bodies, string path variables). The standard body covers every code in the status table.
- Affects: spec.md §4.2 and NFR-11, design.md §6, test-plan.md T-04, slices.md (00-skeleton tests)

## D-028: Detail codes are a separate enum
- Status: Active
- Made in: 00-skeleton
- Context: The spec §4.1 validation codes only ever appear inside `details`. The top-level code for a validation failure is `INVALID_WORKFLOW_DEFINITION`. Sharing one enum would force each detail code to have a meaningless HTTP status.
- Decision: `domain/DetailCode` holds the §4.1 codes, and `ErrorDetail.code` is a `DetailCode`. `ErrorCode` holds only top-level codes, and each one has an HTTP status in the api layer's single table. A test enforces this. No change to the API response.
- Affects: design.md §6

## D-029: Priority is required (no default)
- Status: Active
- Made in: 01-register (research review)
- Context: Reconsidered D-026. A silent default of 0 hides client mistakes: a step that forgot its priority quietly sorts among the other steps instead of being rejected. Requiring it keeps claim order explicit and keeps the stored definition exactly as the client meant it.
- Decision: `priority` is required on every step. A missing or `null` `priority` is a validation error with detail code `PRIORITY_REQUIRED`, collected with the other problems into `details` of `400 INVALID_WORKFLOW_DEFINITION`. Any `int` is still accepted, negative included (D-013). A non-integer value (e.g. a string) is a JSON type error, `400 MALFORMED_REQUEST`. This adds one code beyond the exercise's validation list; listed in the README as an assumption. `DetailCode` gains `PRIORITY_REQUIRED` when slice 01 is implemented.
- Affects: spec.md §2.1 and §4.1, design.md §5, test-plan.md T-16, slices.md (01-register, 07-readme)

## D-030: Wrong JSON types are rejected, never converted
- Status: Active
- Made in: 01-register (research interview)
- Context: By default Jackson 3 converts some wrong types silently: `"10"` becomes 10, `1.5` becomes 1, `123` becomes `"123"`. That contradicts D-029 and spec §4.2, which say a wrong type is `MALFORMED_REQUEST`.
- Decision: Number fields accept only JSON integers in `int` range (`"10"`, `""`, `1.5` and `1.0` are rejected). Text fields accept only JSON strings. Any wrong type is `400 MALFORMED_REQUEST`. This applies to every endpoint.
- Affects: spec.md §4.2, design.md §6, test-plan.md T-28, slices.md (01-register)

## D-031: How definition problems are found and reported
- Status: Active
- Made in: 01-register (research interview)
- Context: Spec §4.1 listed the codes but not how they combine, or what `details` looks like.
- Decision:
  - A `null` element in `steps` is treated as an empty step, so it reports `STEP_ID_REQUIRED`, `PRIORITY_REQUIRED` and `INVALID_MAX_ATTEMPTS`.
  - A `null` or blank entry in `dependencies` is `UNKNOWN_DEPENDENCY`.
  - The 128-character limit applies to `workflowName` and each `stepId`, not to `dependencies` entries. An invalid entry there can never match a valid step.
  - The limit of 1,000 dependencies per step counts distinct entries, after de-duplication (D-014).
  - Exceeding a limit does not stop the other checks. All problems are still collected.
  - Cycle detection is skipped when there is any `DUPLICATE_STEP_ID`, because the graph is ambiguous.
  - One detail per violation. The same bad dependency repeated within one step is reported once, at its first position.
  - `field` is an indexed path, e.g. `steps[2].maxAttempts` or `steps[2].dependencies[0]`. It is omitted for `DEPENDENCY_CYCLE`, which has no single location.
  - `details` follow request order: workflow-level problems, then each step in order, then the cycle.
- Affects: spec.md §4.1, NFR-5 and NFR-6, design.md §5, test-plan.md T-13, T-14, T-17, T-20 and T-23

## D-032: Allowed characters in workflow names and step ids
- Status: Active
- Made in: 01-register (research interview)
- Context: Names and step ids are used in URLs. Tested on the slice 00 app: Tomcat rejects a path with an encoded `/` or `\` with its own HTML 400 page, before Spring runs. A workflow named `a/b` could be registered but never fetched or started.
- Decision: `workflowName` and `stepId` may contain only ASCII letters, digits, `.`, `-` and `_`. Anything else, including any space, is detail code `INVALID_CHARACTER`. A missing or blank value reports only its `..._REQUIRED` code. Values are never trimmed or changed. Like D-029, this goes beyond the exercise's validation list and is listed in the README as an assumption.
- Affects: spec.md §2.1 and §4.1, test-plan.md T-27, slices.md (01-register)

## D-033: Get workflow definition endpoint and Location header
- Status: Active
- Made in: 01-register (research interview)
- Context: A `201` usually carries a `Location` header, but there was no endpoint for it to point to.
- Decision: Add `GET /workflows/{workflowName}`, which returns `200` with the same body as registration, or `404 WORKFLOW_NOT_FOUND`. The registration `201` carries `Location: /workflows/{workflowName}`. This extends the paths in D-020 and the response in D-024. Both stay active.
- Affects: spec.md §2.1 and §2.7, test-plan.md T-10 and T-29, slices.md (01-register)

## D-034: The validator turns a draft into a definition
- Status: Active
- Made in: 01-register (research interview)
- Context: The validator must accept incomplete data, but `WorkflowDefinition` should always be valid, and `domain` cannot see the api request types.
- Decision: `WorkflowDefinitionDraft` and `StepDefinitionDraft` are domain records with nullable fields. The api maps its request to a draft, and `DefinitionValidator` turns a draft into a `WorkflowDefinition`. Stored dependencies keep request order, first occurrence first. How to stop other code from building a `WorkflowDefinition` directly is still open, see the slice 01 research.
- Affects: design.md §2 and §5, spec.md §2.1, test-plan.md T-21

## D-035: Unknown JSON fields are rejected
- Status: Active
- Made in: 01-register (research interview)
- Context: Jackson 3 ignores unknown fields by default. A misspelled `dependecies` would register a step with no dependencies, and that step would run too early.
- Decision: A request body with a field the API does not define is `400 MALFORMED_REQUEST`, at any level of the body and on every endpoint. Clients cannot send extra fields. Listed in the README as an assumption.
- Affects: spec.md §4.2, design.md §6, test-plan.md T-28, slices.md (01-register)

## D-036: The names `.` and `..` are rejected
- Status: Active
- Made in: 01-register (research interview)
- Context: Both pass the character rule in D-032, but many HTTP clients collapse them in URLs (`/workflows/..` becomes `/`), so the workflow or step may be unreachable.
- Decision: A `workflowName` or `stepId` that is exactly `.` or `..` is `INVALID_CHARACTER`. Dots inside a longer value, such as `v1.2`, stay allowed. This extends D-032, which stays active.
- Affects: spec.md §2.1 and §4.1, design.md §5, test-plan.md T-27, slices.md (01-register)
