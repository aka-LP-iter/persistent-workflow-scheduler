# Decision log

Rules:
- Append only. Never edit or delete an entry's decision text.
- To change a decision, add a new entry and set the old one's status to `Superseded by D-xxx`.
- When adding or superseding a decision, update every doc listed under **Affects** in the same commit.
- Agents read **Active** entries only.
- From D-037 on, every entry states its **Trade-off** and how it works **In production**. `docs/tradeoffs.md` holds the same for every active decision, and is updated in the same commit.

Format:
```
## D-xxx: Title
- Status: Active | Superseded by D-yyy
- Made in: <slice / pre-build>
- Context: why it came up
- Decision: what was decided
- Trade-off: what we give up
- In production: how it scales or what replaces it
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
- Status: Superseded by D-039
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
- Status: Superseded by D-069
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
- Status: Superseded by D-037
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
- Status: Superseded by D-038
- Made in: 01-register (research interview)
- Context: Jackson 3 ignores unknown fields by default. A misspelled `dependecies` would register a step with no dependencies, and that step would run too early.
- Decision: A request body with a field the API does not define is `400 MALFORMED_REQUEST`, at any level of the body and on every endpoint. Clients cannot send extra fields. Listed in the README as an assumption.
- Affects: spec.md §4.2, design.md §6, test-plan.md T-28, slices.md (01-register)

## D-036: The names `.` and `..` are rejected
- Status: Superseded by D-037
- Made in: 01-register (research interview)
- Context: Both pass the character rule in D-032, but many HTTP clients collapse them in URLs (`/workflows/..` becomes `/`), so the workflow or step may be unreachable.
- Decision: A `workflowName` or `stepId` that is exactly `.` or `..` is `INVALID_CHARACTER`. Dots inside a longer value, such as `v1.2`, stay allowed. This extends D-032, which stays active.
- Affects: spec.md §2.1 and §4.1, design.md §5, test-plan.md T-27, slices.md (01-register)

## D-037: Allowed characters in workflow names and step ids, with inner spaces
- Status: Active
- Made in: 01-register (review against the exercise)
- Context: Replaces D-032 and D-036. The exercise only calls a name or step id invalid when it is missing, blank or duplicated, so rejecting `my workflow` was too strict. Spaces work in URLs as `%20` (tested). An encoded `/` or `\` does not: Tomcat rejects it before Spring runs (tested).
- Decision: `workflowName` and `stepId` may contain ASCII letters, digits, `.`, `-`, `_`, and spaces between other characters. A leading or trailing space, any other character, or a value that is exactly `.` or `..` is detail code `INVALID_CHARACTER`. A missing or blank value reports only its `..._REQUIRED` code. Values are never trimmed or changed. The `Location` header is URL-encoded.
- Trade-off: Still stricter than the exercise: names with accented letters or other symbols are rejected. Listed in the README as an assumption.
- In production: Allowing more characters later is safe. If free-form names are needed, add a separate display name and keep this as the identifier.
- Affects: spec.md §2.1 and §4.1, design.md §5, test-plan.md T-27 and T-29, slices.md (01-register), tradeoffs.md

## D-038: Unknown JSON fields are rejected only when registering a workflow
- Status: Active
- Made in: 01-register (review against the exercise)
- Context: Replaces D-035. The exercise's example requests carry `runId`, `stepId` and `workflowName` in the body, while our API has them in the URL (D-020). Rejecting unknown fields everywhere made those examples fail with 400 (tested).
- Decision: `POST /workflows` rejects unknown fields at any level with `400 MALFORMED_REQUEST`, because a misspelled `dependecies` would silently drop a dependency. All other endpoints ignore unknown fields. If an id appears in both the URL and the body, the URL is used.
- Trade-off: A body id that differs from the URL is ignored, not reported. A typo on those endpoints is still caught, because all their fields are required.
- In production: New optional fields can be added to the run endpoints without breaking older servers during a rolling deploy. For registration, deploy servers before clients.
- Affects: spec.md §2 and §4.2, design.md §6, test-plan.md T-28, T-30, T-51, T-73 and T-100, slices.md (01 to 04), tradeoffs.md

## D-039: Size limits, without a maximum for maxCount
- Status: Active
- Made in: 01-register (review against the exercise)
- Context: Replaces D-021. The exercise only says `maxCount` must be greater than 0, so rejecting 101 refused valid input.
- Decision: At most 1,000 steps per workflow, 1,000 distinct dependencies per step, names and ids up to 128 characters, request body up to 1 MB. Exceeding one returns 400. `maxCount` and `maxAttempts` only need to be at least 1.
- Trade-off: One worker can claim every runnable step in a run. A very high `maxAttempts` with immediate retries (D-010) can repeat a failing step for a long time.
- In production: Cap claims per worker through configuration, based on measured load. Add retry backoff before limiting attempts.
- Affects: spec.md §2.3, §4.1, §4.2 and NFR-5 to NFR-7, test-plan.md T-23, T-42 and T-46, slices.md (01, 03), tradeoffs.md

## D-040: At most 100 problems are returned in details
- Status: Active
- Made in: 01-register (decision audit)
- Context: Extends D-031. With no cap, a 1 MB request of empty steps produced a 99 MB response (tested).
- Decision: `details` holds the first 100 problems in D-031 order. `message` always states the total number found. The validator counts the rest without storing them.
- Trade-off: A client with more than 100 problems needs more than one round to see them all.
- In production: The response size stays bounded whatever the input, so no change is needed.
- Affects: spec.md §2.1 and §4.1, design.md §5, test-plan.md T-23, tradeoffs.md

## D-041: HTTP-level error codes live in the api package
- Status: Active
- Made in: 01-register (decision audit)
- Context: Extends D-027 and D-028. `domain/ErrorCode` also held `MALFORMED_REQUEST`, `ENDPOINT_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE` and `INTERNAL_ERROR`. The domain would change when the transport changes, which breaks single responsibility.
- Decision: Those five move to `api/ApiErrorCode`. `domain/ErrorCode` keeps business codes only. A test still checks that every code in both enums has an HTTP status. Response bodies do not change.
- Trade-off: Two top-level code enums instead of one, and a small refactor of slice 00 code.
- In production: The domain can be reused behind a queue or gRPC without carrying HTTP codes.
- Affects: design.md §6, slices.md (01-register), tradeoffs.md

## D-042: Only the validator creates a WorkflowDefinition
- Status: Active
- Made in: 01-register (decision audit)
- Context: Closes the question left open in D-034. A record's constructor is public, so any code could skip the validator.
- Decision: `WorkflowDefinition` and `StepDefinition` stay plain records. An ArchUnit rule fails the build if production code other than `DefinitionValidator` calls their constructors. Cycle detection moves into its own `CycleDetector` class, so the validator does not change when the graph algorithm does. No interfaces and no rule framework.
- Trade-off: Enforced by a test, not by the compiler.
- In production: The database adapter becomes a second allowed caller, so it can load stored definitions without re-running rules that may have been tightened since.
- Affects: design.md §2 and §5, test-plan.md T-09, slices.md (01-register), tradeoffs.md

## D-043: Definitions are not updatable yet; versioning is the planned path
- Status: Active
- Made in: 01-register (review against the exercise)
- Context: Extends D-005. Three options were compared: no updates, versioned definitions now, or updates in place that are blocked while a run is active. The exercise asks to store a definition and never mentions updating one. Definitions are immutable, so a run already keeps the one it started with.
- Decision: Registering an existing name stays `409 WORKFLOW_ALREADY_EXISTS`. Versioning is designed in design.md §8.5 and not built. Blocking updates during a run is rejected: it protects nothing, because runs keep their own definition. A run with a stuck step never finishes (D-018), so updates could be blocked forever, and the check would need a lock across all runs of a workflow.
- Trade-off: Fixing a definition means registering it under a new name.
- In production: Add versions as in design.md §8.5. Existing runs are unaffected. Clients that rely on the `409` to detect a name clash would need to adapt.
- Affects: design.md §8.4 and §8.5, tradeoffs.md

## D-044: A run's lock is created with the run
- Status: Superseded by D-057
- Made in: 01-register (decision audit)
- Context: Extends D-003. design.md §4 created a lock on first use, before looking up the run. Every request with an unknown `runId` would leave a lock in memory forever.
- Decision: Starting a run creates its lock before the run becomes visible. `withRunLock` only looks locks up, and a missing one means `404 RUN_NOT_FOUND`.
- Trade-off: One lock object is kept for each run until restart, like the run itself.
- In production: The lock becomes `SELECT … FOR UPDATE` on the run row. That changes `withRunLock` as well as the repositories. The domain does not change.
- Affects: design.md §4 and §8.1, test-plan.md T-48, slices.md (02, 03), tradeoffs.md

## D-045: requestId and workerId that are too long
- Status: Active
- Made in: 01-register (decision audit)
- Context: The 128-character limit covers them, but no error code existed. `workerId` is also written to log lines, where a line break could forge an entry.
- Decision: A `requestId` or `workerId` over 128 characters is `400 ID_TOO_LONG`, checked right after the blank check. Their characters are not restricted, because they never appear in a URL. Line breaks and other control characters are escaped when logged.
- Trade-off: One more error code than the exercise lists.
- In production: Structured JSON logging does the escaping. With authentication, `workerId` comes from the worker's identity.
- Affects: spec.md §2.2 to §2.4, §4.2 and NFR-14, test-plan.md T-33, T-47, T-73 and T-106, slices.md (02 to 04), tradeoffs.md

## D-046: Details of how definition problems are reported
- Status: Active
- Made in: 01-register (plan)
- Context: Extends D-031 and D-040, which leave open the order within a step, which duplicate is reported, and what messages may contain. A message that repeats a client value is also a size risk: a 900 KB `stepId` repeated in 100 messages would give a response of about 90 MB.
- Decision:
  - Within a step, problems are ordered `stepId`, `priority`, `maxAttempts`, `dependencies`. For one value: required, else character then length, then duplicate. For `dependencies`: the limit first, then entries by position. Workflow-level problems are ordered `workflowName`, then `steps`.
  - `DUPLICATE_STEP_ID` is reported on the second and each later occurrence, not on the first.
  - Messages never repeat a client value, because `field` locates the problem. The one exception is the `DEPENDENCY_CYCLE` message, which lists each remaining step id once. The `WORKFLOW_NOT_FOUND` message does not repeat the name from the URL. The `WORKFLOW_ALREADY_EXISTS` message may, because that name has passed validation.
  - If a step's id has a bad character or is too long, steps that depend on it do not also get `UNKNOWN_DEPENDENCY`.
- Trade-off: Messages are less specific, so clients must read `field`.
- In production: No change needed. Responses stay bounded, and a UI can highlight fields from the paths.
- Affects: spec.md §4.1, design.md §5, test-plan.md T-14, T-17, T-20 and T-23, slices.md (01-register), tradeoffs.md

## D-047: Responses are always JSON, whatever the Accept header says
- Status: Active
- Made in: 01-register (review)
- Context: Extends D-027, which says a client error is never reported as a 500. With `Accept: application/xml`, Spring could not write the JSON error body, so an invalid definition or an unknown workflow became an empty 500. A valid registration got a 406 although the definition was stored (all tested).
- Decision: The `Accept` header is ignored on every endpoint of our API, and every response is JSON, never a 406. `/actuator/health` is not covered: Actuator does its own negotiation and can still answer 406 (tested). It only reads, so nothing is lost.
- Trade-off: A client that accepts only another format gets JSON anyway, instead of a 406.
- In production: No change needed. If a second format is ever added, turn negotiation back on and refuse unsupported formats before any state changes.
- Affects: spec.md §2, design.md §6, test-plan.md T-08, slices.md (01-register), tradeoffs.md

## D-048: Repeated JSON fields are rejected
- Status: Active
- Made in: 01-register (review)
- Context: Jackson keeps the last of two fields with the same name. A step with `"dependencies": ["a"], "dependencies": []` was stored with no dependencies (tested), so it would run too early. This is the harm D-038 guards against.
- Decision: A field that appears twice in the same JSON object is `400 MALFORMED_REQUEST`, at any level of the body and on every endpoint. Unlike an unknown field (D-038), a repeated one is never useful, and it makes the request ambiguous.
- Trade-off: The parser tracks the field names of each object, a small cost per request.
- In production: No change needed. The body size limit (D-039) bounds the cost.
- Affects: spec.md §2 and §4.2, design.md §6, test-plan.md T-28, slices.md (01-register), tradeoffs.md

## D-049: Starting a run checks the workflow before the requestId
- Status: Active
- Made in: 02-start-run (research review)
- Context: Spec §2.2 listed the errors for starting a run, but not which one wins when the workflow is unknown and the `requestId` is also invalid.
- Decision: The workflow exists (`404 WORKFLOW_NOT_FOUND`) → `requestId` is present (`400 REQUEST_ID_REQUIRED`) → `requestId` is not too long (`400 ID_TOO_LONG`). The first failure wins. This matches the completion order in D-017. A body that cannot be parsed is still `400 MALFORMED_REQUEST` before any of these checks.
- Trade-off: One problem per request, and the answer reveals whether a workflow exists.
- In production: Check authorization first.
- Affects: spec.md §2.2, test-plan.md T-34, slices.md (02-start-run), tradeoffs.md

## D-050: A new run's 201 carries a Location header
- Status: Active
- Made in: 02-start-run (research review)
- Context: Registration returns a `Location` header (D-033). Spec §2.2 did not say whether starting a run does.
- Decision: The `201` for a new run carries `Location: /runs/{runId}`, which points to the run summary. The `200` for a repeated request does not, because nothing was created. Its body has the `runId`.
- Trade-off: One more part of the response to keep stable.
- In production: If a version prefix such as `/v1` is added to the paths, the header must include it.
- Affects: spec.md §2.2, test-plan.md T-30 and T-31, slices.md (02-start-run), tradeoffs.md

## D-051: How a run is loaded, changed and saved
- Status: Active
- Made in: 02-start-run (plan)
- Context: Extends D-003. design.md §4 said `withRunLock` always ends with a save, but the summary and a repeated start also use it and change nothing. design.md §3 called each `Run` "a snapshot copy", which could be read as "copied on every load".
- Decision: `withRunLock` does lock → load → operation → unlock, and does not save. One method on top of it, added in slice 03, is for changes and also saves. Claim and complete must use that one. The in-memory repository stores runs by reference, and the run lock is what makes that safe. The snapshot in a run is its workflow definition.
- Trade-off: A change made through `withRunLock` directly would never be saved, and in memory no test would notice. The single change method is the protection.
- In production: Reads become plain queries, and only changes write to the database.
- Affects: design.md §3 and §4, slices.md (03-claim), tradeoffs.md

## D-052: requestId is used exactly as sent
- Status: Active
- Made in: 02-start-run (plan)
- Context: Extends D-006. No doc said whether a `requestId` is trimmed or changed before it is compared.
- Decision: It is never trimmed, and upper and lower case differ. `"r1"` and `" r1"` are different requests. This matches names and step ids (D-037).
- Trade-off: A client that adds a stray space when it retries starts a second run.
- In production: No change needed.
- Affects: spec.md §2.2, test-plan.md T-32, slices.md (02-start-run), tradeoffs.md

## D-053: The assessment is the master set of requirements
- Status: Active
- Made in: between slices 02 and 03
- Context: `spec.md` called itself a restatement of the exercise, but the exercise text was not in the repo. So nobody could tell which rules came from the exercise and which were our own choices, for example whether the `stepId` tie-break in claim order could change.
- Decision: The exercise text is kept word for word in `docs/assessment.md` and outranks every other doc. Other docs may add detail where it is silent, but never contradict it. A rule in `spec.md` with no decision ID restates the assessment; every place we go beyond it is listed in `tradeoffs.md`, "Beyond the exercise". A change that would contradict the assessment is not made: the agent stops and asks the human. Checked on adding it: no current rule contradicts the assessment.
- Trade-off: One more doc to read first, and the assessment wording cannot be refined in place. Rules it fixes (claim order, per-run claim input) cannot be changed for throughput.
- In production: The assessment's role is taken by product requirements or an API contract owned outside the team.
- Affects: assessment.md, spec.md (header), AGENTS.md (read order, source-of-truth docs), tradeoffs.md, research-slice and review-slice commands (both copies)

## D-054: Readiness is tracked as it changes
- Status: Active
- Made in: between slices 02 and 03
- Context: The planned claim scanned the whole run for runnable steps on every claim, O(V log V + E). A claim from any run (D-055) also has to ask every run "do you have runnable steps?" after every change, which would be a second scan each time.
- Decision: Each step keeps `unmetDependencies`: how many of its distinct dependencies have not `succeeded`. Each run keeps a ready set: its runnable steps, sorted by `ClaimOrder` (priority desc, stepId asc), which replaces `ClaimSelector` as the one home of the order rule. Run creation fills both. T1 removes the step from the set. T2 lowers each dependent's count by one and adds any dependent that reaches 0. T3 puts the step back. T5 leaves the set alone, because a blocked step always has a dependency that never succeeded, so it was never in the set (asserted, not handled). A claim takes the first `maxCount` steps of the set. `Run.hasRunnableSteps()` is "the set is not empty". The runnable rule (R-1) and claim order (R-3) do not change. The full scan stays in the tests as an oracle that the set must always match.
- Trade-off: Counters and the set must stay in step with step statuses. A missed or repeated update would leave a step stuck or run it too early. Invariants I-10 and I-11 and the oracle test guard this. Success now costs O(d log n) for d dependents, instead of O(1).
- In production: An `unmet_dependencies` column, updated in the same transaction as the status, and a partial index on ready steps (design §8.1).
- Affects: spec.md §1, state-machine.md §2 and §4 and §5, design.md §1 and §2 and §5 and §8.1, test-plan.md (T-52, T-53, T-74, T-75, T-90, T-104), slices.md (03, 04, 05), tradeoffs.md

## D-055: Workers can claim from any run, and ready runs take turns
- Status: Superseded by D-058
- Made in: between slices 02 and 03
- Context: The assessment's claim takes a `runId`, so a worker only claims from runs it knows. A worker can sit idle while another run has runnable steps, and a run no worker knows about is never picked.
- Decision: Add `POST /claims` with `{workerId, maxCount}`, next to the per-run claim, which does not change. `ReadyRuns` (a port in `domain`, `InMemoryReadyRuns` in `persistence`) is a queue of the runs that have runnable steps, without duplicates. A claim from any run takes the run at the head, claims one step from it with the per-run claim, and puts it back at the tail if it still has runnable steps. It repeats until it has `maxCount` steps or the queue is empty. Runs take turns one step at a time. Priority orders steps only within a run, because priorities in different workflows are set by different clients. Each run's place in the queue is set under its lock at the end of every change. Built in a new slice, `05b-claim-any-run`, after blocking, so the queue is kept up to date once against the finished state machine. It is numbered 05b so that the open issues and handoffs that name slice 06 stay correct.
- Trade-off: One index shared by all runs, with a short lock, so operations on different runs are no longer fully independent (NFR-2 reworded). Turns ignore run size and priority. One run lock is taken per step claimed. Workers still poll when nothing is ready.
- In production: A query that picks the least recently served ready run with `FOR UPDATE SKIP LOCKED` (design §8.1), and long polling instead of empty polls (design §8.6).
- Affects: spec.md §1 and §2.8 and R-8 and NFR-2 and NFR-9 and NFR-22 and NFR-23 and §7, state-machine.md §4 and §5, design.md §1 and §2 and §4 and §5 and §8, test-plan.md (T-91 to T-98, T-103, T-104, T-107), slices.md (03, 05b, 06), tradeoffs.md

## D-056: Each platform owns its data, and changes go through it
- Status: Active
- Made in: between slices 02 and 03
- Context: D-055 made every change to a run also update a queue shared by all runs, under a second lock, with a lock-order rule and invariant I-12. The cross-run claim reached into run state, and run code had to know about it.
- Decision: The service has three platforms. Each is one application service plus the store that only it uses. **Workflow** (`WorkflowService`, `WorkflowDefinitionRepository`) owns definitions. **Run** (`RunService`, `RunRepository`) owns runs, their steps and ready sets, each run's lock, and the `(workflowName, requestId)` index. **Dispatch** (`DispatchService`) owns the turn order for claims from any run. A platform reads or changes another platform's data only by calling its service. Calls go one way: Dispatch → Run → Workflow, and Run never calls Dispatch. The layered package layout in AGENTS.md stays. This is an ownership rule inside it, enforced by an ArchUnit test: only the owning service depends on a store.
- Trade-off: A read across platforms goes through the owner's service, which can cost more than reading the data directly. For example, Dispatch asks Run which runs have work instead of keeping its own list. The packages don't show the platforms; design.md §2 and the ArchUnit rule do.
- In production: Each platform can become its own service with its own database. Workflow and Run talk only when a run starts, because the run keeps a snapshot. Run publishes events, such as "a step became runnable", that other platforms consume without writing to its tables.
- Affects: AGENTS.md (design rules), design.md §1 and §2, test-plan.md (T-54), slices.md (03), tradeoffs.md

## D-057: A run's lock is stored with the run
- Status: Superseded by D-072
- Made in: between slices 02 and 03
- Context: Supersedes D-044. A run's data was spread over three maps: `RunLocks`, the runs by id, and the idempotency index. D-044 had to make sure the lock existed before the run became visible. Under D-056, the lock is the Run platform's data.
- Decision: `InMemoryRunRepository` keeps one entry per run, holding the run and its lock, created together inside the idempotent `createIfAbsent`. `RunRepository.findLock(runId)` returns the lock. `RunService` still takes and releases it, so locking stays in the application layer. An unknown `runId` has no entry, so it gets `404 RUN_NOT_FOUND` and nothing is created. `RunLocks` is removed. Built in slice 03, which changes `RunService` anyway (D-051).
- Trade-off: The repository port names `java.util.concurrent.locks.Lock`, which `domain` may use (`java.*` only). One lock object is kept per run until restart, as before.
- In production: The lock is `SELECT … FOR UPDATE` on the run row, which is a repository call. The lock was always going to belong to the store.
- Affects: design.md §3 and §4 and §8.1, test-plan.md (T-48), slices.md (03), tradeoffs.md

## D-058: A claim from any run serves the least recently served run
- Status: Active
- Made in: between slices 02 and 03
- Context: Supersedes D-055. Its `ReadyRuns` queue was Dispatch data that the Run platform had to keep up to date, which breaks D-056, and it needed a second lock, a lock-order rule and I-12.
- Decision: `POST /claims` with `{workerId, maxCount}` stays as in D-055, next to the unchanged per-run claim. `DispatchService` keeps only `lastServed` per run: a number from a counter that grows by one each turn. It is a counter and not a clock, so tests are deterministic. To claim, it asks `RunService.runsWithRunnableSteps()`, which leaves out any run whose lock is held instead of waiting for it. It orders those runs least recently served first, with runs never served first and ties broken by `runId`. It then goes through them taking one step per turn with `RunService.tryClaim(runId, workerId, 1)`, which also skips a run whose lock is held or that has nothing left, and gives each run served a new `lastServed`. It repeats passes until it has `maxCount` steps or a pass claims nothing. The Run platform does not know Dispatch exists. Losing the turn order, for example on restart, costs fairness only. Priority orders steps only within a run, because priorities in different workflows are set by different clients. Built in slice `05b-claim-any-run`, after blocking, numbered 05b so that the open issues and handoffs that name slice 06 stay correct.
- Trade-off: Each claim from any run looks at every run, finished ones included, instead of the head of a queue: O(R) short lock attempts for R runs. A run busy with another operation is skipped for that claim, so the no-idle guarantee holds when nothing else runs at the same moment. Turns ignore run size and priority. Workers still poll when nothing is ready.
- In production: The `ready_step` partial index answers which runs have work. Dispatch's own `run_turn` table holds `last_served_at`. `FOR UPDATE SKIP LOCKED` does what `tryLock` does (design §8.1). Long polling on the Run platform's "step became runnable" event replaces empty polls (design §8.6).
- Affects: spec.md §1 and §2.8 and R-8 and NFR-2 and NFR-9 and NFR-22 and NFR-23 and §7, state-machine.md §4 and §5, design.md §1 and §2 and §4 and §5 and §8, test-plan.md (T-91 to T-98, T-103, T-104, T-107), slices.md (05b, 06), tradeoffs.md

## D-059: A claim checks the run before its input
- Status: Active
- Made in: 03-claim (research review)
- Context: Spec §2.3 lists the claim errors but not which wins, for example for an unknown run with a blank `workerId`.
- Decision: The run exists (`404 RUN_NOT_FOUND`) → `workerId` is present (`400 WORKER_ID_REQUIRED`) → `workerId` is not too long (`400 ID_TOO_LONG`) → `maxCount` is present and at least 1 (`400 INVALID_MAX_COUNT`). The first failure wins. The checks run before the run lock is taken. This matches D-017 and D-049. A body that cannot be parsed is still `400 MALFORMED_REQUEST` first.
- Trade-off: One problem per request, and the answer reveals whether a run exists.
- In production: Check authorization first.
- Affects: spec.md §2.3, test-plan.md T-47 and T-48, slices.md (03-claim), tradeoffs.md

## D-060: A run's version goes up once per change, inside the run
- Status: Active
- Made in: 03-claim (research review)
- Context: D-002 gives `Run` a `version` for later optimistic locking, but no doc says when it changes.
- Decision: Each `Run` method that changes state adds 1 to `version` once per call, and only if it changed something. A claim that returns `[]` leaves it unchanged. `RunService` never sets it. A database adapter remembers the version it loaded and compares against that when it writes.
- Trade-off: Each new changing method must remember to bump the version; a test per method checks it. The version has no reader in the in-memory service.
- In production: `UPDATE workflow_run SET version = ? WHERE run_id = ? AND version = ?` with the loaded version, or ignored when the row lock (design §8.1) is used.
- Affects: design.md §2 and §8.1, tradeoffs.md

## D-061: Transition log lines are written under the run lock
- Status: Active
- Made in: 04-complete (plan)
- Context: Claim lines were logged after the run lock was released, so a failed completion (T3) and an immediate re-claim by another thread could be logged in reverse order. NFR-14 said nothing about order. Resolves the open issue on log order from slice 03.
- Decision: The change method logs the `step_transition` lines after the save and before the unlock, for claims and completions. So the lines of one run appear in the order its changes were applied.
- Trade-off: Writing the log line holds the run lock a little longer. Only that run waits, and a line is microseconds with the default console appender.
- In production: The audit history is the `step_attempt` table or event log written in the same transaction (design §8.3); log lines are for operators and may use an async appender.
- Affects: design.md §4 and §7, spec.md NFR-14, test-plan.md T-76, tradeoffs.md, slices.md (04-complete)

## D-062: A `pending → blocked` log line describes the blocked step itself
- Status: Active
- Made in: 05-blocking-run-status (plan)
- Context: NFR-14 requires `workerId` and `attemptNumber` on every `step_transition` line, but a step blocked by T5 was never claimed: its `lastWorkerId` is `null` and its `attemptCount` is 0 (I-6).
- Decision: The line carries the blocked step's own values, like every other line: `attemptNumber=0` and an empty `workerId=`. Empty is unambiguous because a real `workerId` is never blank. The cause is the `in_progress → failed` line written just before it, under the same lock (D-061). Blocked lines follow it in the T5 walk order.
- Trade-off: A reader looks one line up to find which failure caused the block.
- In production: The audit table (design §8.3) can carry a `caused_by_step_id` column.
- Affects: spec.md NFR-14, design.md §7, test-plan.md T-81, tradeoffs.md

## D-063: The run store lists its run ids, and the run lock can be waited for or skipped
- Status: Active
- Made in: 05b-claim-any-run (plan)
- Context: Design §5 needs `RunService.runsWithRunnableSteps()` to look at every run, but the `RunRepository` port had no method that lists runs. `tryClaim` must save and log like `claim`, but the change method (D-051) was built on a blocking `lock()`, and a second change method for `tryLock` would weaken D-051's protection.
- Decision: `RunRepository.runIds()` returns every stored run id as a new unmodifiable list. It is weakly consistent: a run created during the call may be missing, and the next claim sees it. In `RunService`, the one read method (`withRunLock`) and the one change method (`changeRun`) each take a lock mode: wait (`lock()`) or skip (`tryLock()`, giving nothing for a busy run). Start, summary, claim within one run and complete wait, as before. `runsWithRunnableSteps()` and `tryClaim` skip.
- Trade-off: The port lists every run, finished ones included, so listing grows with the number of runs ever started. The lock methods carry a mode argument that most callers set to wait.
- In production: The `ready_step` partial index answers which runs have work, so nothing lists all runs. `FOR UPDATE SKIP LOCKED` is the skip mode, `FOR UPDATE` the wait mode (design §8.1).
- Affects: design.md §3 and §4, tradeoffs.md

## D-064: Ties in turn order compare runId as text
- Status: Active
- Made in: 05b-claim-any-run (plan)
- Context: R-8 and design §5 break ties between ready runs "by `runId`" without saying how. Ties only happen between runs never served, because every turn gets a new counter value.
- Decision: Ties compare `runId` with `String.compareTo`, so `run-10` comes before `run-2`. This is the same rule as `stepId` in R-3, and it needs no knowledge of the `run-N` format (D-015).
- Trade-off: Among never-served runs, the order is not the order they started once there are ten or more.
- In production: Ties are broken by the `run_turn` row's creation time or by id, whichever the index gives cheaply; fairness does not depend on it.
- Affects: spec.md R-8, design.md §5, test-plan.md T-93, tradeoffs.md

## D-065: Turn order and NFR-23 hold between claims from any run that do not overlap
- Status: Active
- Made in: 05b-claim-any-run (plan)
- Context: `DispatchService` reads `lastServed` before claiming and writes it after, outside any run lock (design §4). Two claims from any run at the same moment can read the same values and both serve the same run first, so a run can get two turns while another waits. NFR-23 allowed an exception for a busy run only.
- Decision: The turn order (R-8) and NFR-23 are guaranteed between claims from any run that do not overlap in time. Overlapping claims may serve the same run more than once while another waits. Safety is unchanged: each step is claimed once, under its run lock. No dispatch-wide lock is added, because a run lock stays the only lock in the service (design §4).
- Trade-off: Under heavy concurrent polling, turns are approximately fair, not exactly. T-97 checks fairness with one thread; T-98 checks safety only.
- In production: Dispatch's `run_turn` rows are taken with `FOR UPDATE SKIP LOCKED`, so overlapping claims pick different runs (design §8.1).
- Affects: spec.md NFR-23, design.md §4 and §5, test-plan.md T-97 and T-98, tradeoffs.md

## D-066: A run skipped as busy is left out for the rest of that claim, and NFR-22 and NFR-23 say so
- Status: Active
- Made in: 05b-claim-any-run (review, S-1)
- Context: A claim from any run leaves out a run whose lock another operation holds when it lists the runs, and drops a run that is busy at its `tryClaim` from later passes (D-058: "skipped for that claim"). NFR-22 excepted only another claim running at the same time, so a completion or summary read holding the only ready run's lock at listing could make a claim return `[]` while work existed. NFR-23 excepted a waiting run "busy at that moment", which reads as the moment of each turn, so a run busy only at listing, free a moment later, could watch another run take several turns in the same claim.
- Decision: The exception in both NFRs is judged when the claim lists the runs and when it tries each run, not at each later turn. A run that another operation holds at either point is left out for the rest of that claim; the next claim sees it again, and it still has the lowest `lastServed`, so it goes first. NFR-22 holds when no other claim is running and no other operation holds a ready run's lock at those points. No code change: this is what the code and D-058 already do.
- Trade-off: For one claim with a large `maxCount`, a run that was busy for a moment can watch another run take several turns. It gets its turn at the next claim.
- In production: `FOR UPDATE SKIP LOCKED` behaves the same way: a row locked when the query runs is skipped for that query only (design §8.1).
- Affects: spec.md NFR-22 and NFR-23, design.md §4 and §5, test-plan.md T-97, tradeoffs.md

## D-067: The 1 MB body limit is checked while Spring MVC reads the body, with its own code
- Status: Active
- Made in: 06-hardening (plan)
- Context: NFR-7 and D-039 limit a request body to 1 MB and say an oversized one gets 400, but nothing enforced it (GitHub issue #2). A servlet filter would raise its error outside `GlobalErrorHandler`, so the answer would not be the standard body.
- Decision: `api/RequestBodyLimit` (a `RequestBodyAdvice`) rejects on `Content-Length` first, otherwise reads at most 1 MB + 1 byte, and throws `RequestBodyTooLargeException` before Jackson parses. Exactly 1,048,576 bytes is allowed. The answer is `400 BODY_TOO_LARGE` with the standard body: 400 rather than HTTP's 413, because D-039 and NFR-7 fix 400. It is a new code, not `MALFORMED_REQUEST`, because the body may be valid JSON.
- Trade-off: A body over Tomcat's 2 MB `max-swallow-size` may see the connection closed before the client reads the 400.
- In production: The gateway or load balancer enforces the size first; this check stays as the second line.
- Affects: spec.md §4.2 and NFR-7, design.md §6, test-plan.md T-105, tradeoffs.md

## D-068: Error messages never echo the request's path or method, and `unexpected_error` logs the method and escaped path
- Status: Active
- Made in: 06-hardening (plan; method added at review, S-3)
- Context: `ENDPOINT_NOT_FOUND` echoed the request path, of any length, and `METHOD_NOT_ALLOWED` echoed the request method, so client input was reflected in responses. The `unexpected_error` log line had no request context (GitHub issue #3).
- Decision: `ENDPOINT_NOT_FOUND` has the fixed message "No endpoint for this method and path", and `METHOD_NOT_ALLOWED` the fixed message "The method is not supported for this endpoint", on every path that answers them (`GlobalErrorHandler` and `/error`). No client value appears in a message, as D-046 does for definition messages. The log keeps the detail: `event=unexpected_error method=… path=…`, with control characters escaped (D-045) by `application/LogValues`, which `TransitionLog` shares.
- Trade-off: The response gives no hint of which path or method was wrong; the client must compare with its own request. Rejected alternative: cap the echoed path at about 200 characters, which keeps the hint but still reflects client input.
- In production: Structured JSON logs carry the same fields; a request id ties the response to the log line.
- Affects: spec.md §4.2, design.md §6 and §7, test-plan.md T-110, tradeoffs.md

## D-069: `/error` answers with the standard body, and the Spring MVC errors with no code are accounted for
- Status: Active
- Made in: 06-hardening (plan; multipart line added in implementation; forwarded 4xx rule written at close, review S-2)
- Context: Supersedes D-027. D-027 let errors outside Spring MVC reach Boot's `/error` with Spring's body, and said the API could not trigger either of its exceptions. A probe showed `GET /error` is reachable directly, so that was wrong (GitHub issue #2).
- Decision: D-027's codes stay: `ENDPOINT_NOT_FOUND` (404), `METHOD_NOT_ALLOWED` (405, with `Allow`), `UNSUPPORTED_MEDIA_TYPE` (415), `INTERNAL_ERROR` (500, generic message, stack trace logged only). A client error is never reported as a 500. New:
  - `api/ApiErrorController` replaces Boot's `BasicErrorController` and answers `/error` with the standard body and a fixed message (D-068). By forwarded status: none (a client called `/error` itself) or 404 → `ENDPOINT_NOT_FOUND`; 405 → `METHOD_NOT_ALLOWED`; 415 → `UNSUPPORTED_MEDIA_TYPE`; 501 and 505 → `400 REQUEST_REJECTED` (caused by the client, D-070); other 5xx → `INTERNAL_ERROR`; any other 4xx → `400 REQUEST_REJECTED`.
  - New code `REQUEST_REJECTED` (400): the request was refused before it reached the API.
  - Spring MVC exceptions that carry their own 4xx status are still rethrown by `GlobalErrorHandler`. Through the real container they are forwarded to `/error` and answered as above, so a 4xx other than 404, 405 and 415 becomes `400 REQUEST_REJECTED`. Under MockMvc, which does not forward, they keep their status with no body. None of them is reachable today (list below), so this is a second line of defence.
  - `spring.servlet.multipart.enabled=false`: the API reads only JSON. With multipart on, a large multipart body got an empty `413` before our code ran; now it gets `415 UNSUPPORTED_MEDIA_TYPE`.
  - Unreachable, each checked over `src/main` on 2026-12-15: `HttpMediaTypeNotAcceptableException` (Accept is ignored, D-047); `MissingPathVariableException` (every `@PathVariable` is in its pattern); `TypeMismatchException` and `ConversionNotSupportedException` (every path variable is a `String`, no other bound parameter); `MissingServletRequestParameterException`, `MissingServletRequestPartException`, `ServletRequestBindingException` (no `@RequestParam`, `@RequestPart`, `@RequestHeader`, `@CookieValue` or `@MatrixVariable`); `MethodArgumentNotValidException`, `HandlerMethodValidationException` (no `@Valid`, `@Validated` or constraints); `NoHandlerFoundException` (Spring raises `NoResourceFoundException`, mapped); `AsyncRequestTimeoutException` (no async handlers); `HttpMessageNotWritableException` (responses are records of strings and numbers); `ErrorResponseException` and `ResponseStatusException` (never thrown by our code); `MaxUploadSizeExceededException` (multipart parsing is off).
- Trade-off: Through the container, an unexpected Spring 4xx such as 413 or 431 is reported as a plain 400, so the client loses the specific status. A new endpoint that adds a bound parameter or validation annotation makes one of the unreachable exceptions reachable, and must re-check this list.
- In production: The gateway answers most malformed requests first; an OpenAPI document lists the codes.
- Affects: spec.md §4.2 and NFR-11, design.md §6, test-plan.md T-04 and T-112, slices.md (00 tests, by reference), tradeoffs.md

## D-070: Requests the container rejects before Spring runs get the standard body
- Status: Active
- Made in: 06-hardening (plan, option B chosen by the human; 501 and 505 added at review, M-1)
- Context: Tomcat rejects some requests before Spring runs and answers with its own HTML page: an encoded `/`, `\` or NUL in the path, a request line or headers over 8 KB, an unknown HTTP version, an unknown `Transfer-Encoding` (GitHub issue #5). NFR-11 asks for one body shape for every error.
- Decision: `api/ContainerErrorReportValve` replaces the host's `ErrorReportValve` and writes the standard body when nothing has been written yet: 400 → `REQUEST_REJECTED`; 404 → `ENDPOINT_NOT_FOUND`; 501 and 505 → `400 REQUEST_REJECTED`, because the client's request caused them and a client error is never a 500 (D-069); other 5xx → `500 INTERNAL_ERROR`. Any other status Tomcat raises itself keeps Tomcat's page; none was seen in the probes. It is installed by a host `LifecycleListener` on `BEFORE_START`, in `WebConfig`, because Boot adds its own `ErrorReportValve` from a context customizer after server customizers run: the listener removes any other `ErrorReportValve`, adds ours, and names our class as the host's error valve. Public API only, no reflection. The class is `public` because Tomcat creates it by name. Tomcat's own `JsonErrorReportValve` is not used: its JSON is not our body shape. Rejected option A: keep Tomcat's HTML 400 and record it as an exception.
- Trade-off: One Tomcat-specific class, coupled to a container internal; moving to Jetty or Undertow means redoing it. The status-to-code rule now lives in two places (`ApiErrorController` and the valve), sharing the 501/505 rule and the messages.
- In production: A gateway normalises or rejects such URLs with its own body either way.
- Affects: spec.md §4.2 and NFR-11, design.md §6, test-plan.md T-111, tradeoffs.md

## D-071: Counters are recorded by `RunService` after a change is applied, and are not exposed over HTTP
- Status: Active
- Made in: 06-hardening (plan, optional phase 10 kept by the human)
- Context: NFR-16 (optional) asks for counters of claims, completions, retries, failures and blocked steps.
- Decision: `application/RunMetrics` holds Micrometer counters `scheduler.claims` (steps claimed, not requests), `scheduler.completions{result}`, `scheduler.retries`, `scheduler.steps.failed`, `scheduler.steps.blocked`. `RunService` records them after `changeRun` returns in `claim`, `tryClaim` and `complete`, outside the run lock: counters are thread-safe and need no order, and a rejected change counts nothing. `/actuator/metrics` stays unexposed; only health is (NFR-15), so the HTTP surface does not grow.
- Trade-off: The counters can only be read in-process (tests, a debugger) until a registry is exposed. `RunService` takes a `MeterRegistry`, so every hand-built `RunService` in tests passes a `SimpleMeterRegistry`.
- In production: Expose them through a Prometheus registry behind the management port, and alert on the ratio of failed to claimed steps.
- Affects: spec.md NFR-16, design.md §7, test-plan.md T-108, tradeoffs.md

## D-072: The run store runs work under the run's lock, and a run can be saved and rebuilt from plain values
- Status: Active
- Made in: 08-run-restore (post-submission evaluation)
- Context: Supersedes D-057. An evaluation of the finished exercise found that a database adapter could not be added "without touching the domain", as design §3 and §8.1 and the README claimed. `Run` had only a constructor for a new run and `StepState` is package-private, so code in `persistence` could not rebuild a run from stored rows. And the port handed out a `java.util.concurrent.locks.Lock` for `RunService` to take, which does not map onto a row lock: `SELECT … FOR UPDATE` lasts as long as a transaction, which the adapter must open and close around the work.
- Decision:
  - `Run.snapshot()` returns a `RunSnapshot`: `runId`, `requestId`, the definition, `version`, and per step its `status`, `attemptCount` and `lastWorkerId`, sorted by `stepId`. `Run.restore(RunSnapshot)` rebuilds an equal run. The ready set and the unmet dependency counts are worked out from the statuses (I-10, I-11), so they are never stored. `restore` first checks the stored state could have been reached: exactly the definition's steps, I-1 to I-6, a worker exactly when there is an attempt, `failed` only with no attempts left, `blocked` only with a failed or blocked dependency. Otherwise it throws `IllegalArgumentException` naming the run: a corrupt store, not a client error.
  - `RunRepository` replaces `findById`, `findLock` and `save` with `exists(runId)`, `read(runId, mode, query)` and `update(runId, mode, change, afterSave)`. The adapter holds the run's lock for the whole call, so locking moves from `RunService` into the store. `update` saves after `change` returns and then calls `afterSave` still under the lock, which keeps the log order of D-061; a `change` that throws saves nothing. The wait and skip modes of D-063 become `RunRepository.LockMode`.
  - `InMemoryRunRepository` keeps the run and its lock in one entry, created together (unchanged from D-057), and still stores runs by reference, so it never calls `snapshot` or `restore`. Its `findLock` is no longer on the port: tests use it to make a run busy.
- Trade-off: `RunService` can no longer see or hold a lock, so it cannot hold two runs at once; nothing needs to. `restore` checks every step on every load, which is O(steps + dependencies) per call; the in-memory store does not pay it. `findLock` is public on the in-memory class for tests only. Proved by a test-only store that keeps only snapshots and runs `RunService` unchanged (T-115), not by a real database adapter.
- In production: The PostgreSQL adapter implements `read` and `update` as a transaction: `SELECT … FOR UPDATE` (or `SKIP LOCKED` under skip), load the rows into `Run.restore`, apply, write `Run.snapshot()` back, commit (design §8.1).
- Affects: design.md §2, §3, §4 and §8.1, test-plan.md (T-48, T-113 to T-116), slices.md (08), tradeoffs.md, README.md
