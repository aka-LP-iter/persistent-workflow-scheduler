---
slice: 02-start-run
phase: research
git_commit: d403e04
date: 2026-12-13
status: draft
---

# Research: 02-start-run (start run and run summary)

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
Slices 00 and 01 provide the error model, strict JSON, and stored, immutable workflow definitions that can be read through `WorkflowService.getWorkflow`. Nothing about runs exists: no `Run`, no step state, no run storage, no locks, no run endpoints. This slice adds the `Run` aggregate (creation and summary only), an idempotent in-memory `RunRepository`, sequential run ids, `RunLocks`, and the two endpoints `POST /workflows/{workflowName}/runs` and `GET /runs/{runId}`. The main risk is the start operation: the idempotency entry, the run, its id and its lock must appear in the right order under simultaneous duplicate requests. There is one **CONFLICT** between docs, about whether the summary takes the run lock in this slice. The baseline is green (105 tests on `d403e04`).

## Relevant rules
- spec §2 (preamble): run endpoints ignore unknown fields, and an id in the URL wins over one in the body (D-038). Repeated fields are rejected (D-048).
- spec §2.2: `POST /workflows/{workflowName}/runs` with `{requestId}`. `201` for a new run, `200` for a repeat, body `{runId, workflowName, runStatus}`. All steps start `pending`. `400 REQUEST_ID_REQUIRED`, `400 ID_TOO_LONG`, `404 WORKFLOW_NOT_FOUND`.
- spec §2.5: `GET /runs/{runId}` returns `{runId, workflowName, runStatus, steps[]}`, each step `{stepId, status, attemptCount, lastWorkerId}`. Steps sorted by `stepId` ascending, `lastWorkerId` is `null` until first claimed. `404 RUN_NOT_FOUND`.
- NFR-3: exactly one run per `(workflowName, requestId)`, even under simultaneous duplicates.
- NFR-13: deterministic responses: sorted summary steps, sequential run ids.
- state-machine §1: the five step statuses. Only `pending` is reachable in this slice.
- design §2: `Run` holds `runId`, `workflowName`, `requestId`, the definition snapshot, `Map<String, StepState>` and `version`. `StepState` is mutable, but only inside the aggregate.
- design §3: one map by `runId`, one from `(workflowName, requestId)` to `runId`, and `computeIfAbsent` on the second. Nothing outside the aggregate holds a `StepState`.
- design §4: one `ReentrantLock` per run, created when the run starts. Summary reads take the lock too.
- D-006: the key is the pair. The same `requestId` under another workflow is a separate run. A repeat returns the existing run whatever its status.
- D-015: ids are `run-N`, sequential from 1 per process, from an `AtomicLong`.
- D-038: request records for run endpoints opt out of unknown-field rejection.
- D-044: the lock exists before the run becomes visible. Lock lookup never creates one; a missing lock means `404 RUN_NOT_FOUND`.
- D-045: `requestId` over 128 characters is `ID_TOO_LONG`, checked right after the blank check. Its characters are not restricted.

Not listed for this slice, but they apply:
- D-002: `Run` carries a `version` field.
- D-030: a `requestId` that is not a JSON string is `MALFORMED_REQUEST`.
- D-046: messages never repeat unvalidated client values, so not the `requestId`, nor the `runId` from the URL.
- AGENTS.md: `domain` is pure, so the `AtomicLong` id generator cannot live there.

## What already exists in the code
Paths are under `src/main/java/com/kjhaveri/scheduler/`.

**Reused as is**
- `application/WorkflowService.java:31-35`: `getWorkflow` returns the definition or throws `WORKFLOW_NOT_FOUND`. Gives start run its 404.
- `domain/WorkflowDefinition.java:10-15`, `domain/StepDefinition.java:12-18`: deeply immutable, so a run can keep the reference as its snapshot without copying. `steps` is in request order, not `stepId` order, so the summary must sort.
- `domain/DomainException.java:15-17`: constructor without details, for the new errors.
- `api/GlobalErrorHandler.java:60-68`: already handles `DomainException` and unreadable bodies. No new handler needed.
- `api/JacksonConfig.java:15-35` and `src/main/resources/application.properties:4-7`: strict JSON, applied to every endpoint. Unknown fields are rejected by default (line 7).
- `api/WebConfig.java:15-18`: JSON whatever the `Accept` header says.

**Must change**
- `domain/ErrorCode.java:9-13`: add `REQUEST_ID_REQUIRED`, `ID_TOO_LONG`, `RUN_NOT_FOUND`.
- `api/GlobalErrorHandler.java:33-42`: add their statuses (400, 400, 404). `GlobalErrorHandlerTest.java:22-27` fails if one is missing.
- `domain/DefinitionValidator.java:20` and `:174-176`: the 128 limit and the blank check are private. `requestId` now, and `workerId` in slices 03 and 04, need the same two rules.

**Patterns to follow**
- `domain/WorkflowDefinitionRepository.java:6-16` and `persistence/InMemoryWorkflowDefinitionRepository.java:12-26`: port in `domain`, atomicity stated in its Javadoc, `ConcurrentMap` in the adapter.
- `api/WorkflowController.java:16-44`, `api/RegisterWorkflowRequest.java:12`, `api/WorkflowResponse.java:9-23`: package-private controller and records, with static `from` mapping.

**Tests to reuse** (under `src/test/java/com/kjhaveri/scheduler/`)
- `api/ConcurrentRegistrationTest.java:47-73`: start-gate pattern for T-35.
- `api/WorkflowApiTest.java:25-32` and `:159-167`: full-context setup, and private helpers that register a workflow.
- `ArchitectureTest.java:25-46`: T-01 bans Jackson annotations in `domain`. T-09 covers production code only, but tests should still build definitions through `DefinitionValidator`.

## What this slice must add
- `domain/StepStatus`, `domain/RunStatus`: enums with all statuses from the state machine.
- `domain/StepState`: status, `attemptCount`, `lastWorkerId`; starts at `pending`, 0, `null`.
- `domain/Run`: creation from a definition, `status()` (always `running` until slice 05), `summary()`.
- An immutable summary type returned by `Run.summary()`, so no `StepState` leaves the aggregate.
- `domain/RunRepository` (port) and `persistence/InMemoryRunRepository`, with the idempotency map.
- A run id generator (`AtomicLong`), outside `domain`.
- `application/RunLocks`: create a lock for a new run; look one up without creating it.
- `application/RunService`: start a run (also reporting whether it was created, for 201 or 200) and get a summary.
- `api/`: a run controller, the start request (`@JsonIgnoreProperties(ignoreUnknown = true)`), the start response and the summary response.
- Three error codes and their HTTP statuses.

Not in this slice: claim, complete, real run status, `step_transition` log lines (NFR-14 starts with T1 in slice 03).

## Test-plan rows in scope
- T-30 (A): start a run; the same with `workflowName` in the body → 201, `run-1`, `running`; accepted.
- T-31 (A): same workflow and `requestId` again → 200, same `runId`.
- T-32 (A): same `requestId`, different workflow → new run.
- T-33 (A): blank or missing `requestId`; 129 characters → `REQUEST_ID_REQUIRED`; `ID_TOO_LONG`.
- T-34 (A): unknown workflow → 404 `WORKFLOW_NOT_FOUND`.
- T-35 (C): 20 threads start the same pair at once → one run, all return its id.
- T-36 (U+A): summary of a new run → all `pending`, `attemptCount` 0, `lastWorkerId` null, sorted by `stepId`.
- T-37 (A): summary of an unknown run → 404 `RUN_NOT_FOUND`.
- T-38 (A): three different starts → `run-1`, `run-2`, `run-3`.

## Risks and open questions

### Conflicts
1. **CONFLICT: does the summary take the run lock in this slice?** `docs/design.md` §4 says summary reads take the lock, and that a missing lock is what gives `404 RUN_NOT_FOUND`. `docs/slices.md` puts the summary in slice 02 but `RunService.withRunLock` in slice 03. Both cannot hold as written.
   - Nothing changes a run in slice 02, so an unlocked summary would be safe until slice 03.
   - Option A: move `withRunLock` into slice 02 and have the summary use it. Matches the design from the start; needs a one-line change to `slices.md`.
   - Option B: read without the lock now and switch in slice 03. Keeps `slices.md`, but the code disagrees with the design until then, and `RunLocks` has no reader in this slice.
   - Recommended: A.

### Questions for the human
2. **Which error wins when the workflow is unknown and the `requestId` is also invalid?** No doc says. Spec §2.2 lists the 400s first, but D-017 checks existence (404) before input (400) for completions. Recommended: 404 first, to match D-017. Needs a decision entry.
3. **Does the `201` carry a `Location: /runs/{runId}` header?** D-033 adds one for registration only, and spec §2.2 does not mention one here. Recommended: yes, for consistency, through a decision entry. Otherwise leave it out.

### Risks for the plan
4. **Order inside an idempotent start.** The winner must create the lock, then store the run, then publish the idempotency entry. Otherwise a loser could receive a `runId` that still gives 404.
   - Creating the id, run and lock before the atomic check would leave gaps in `run-N` and orphan locks for every loser. Doing it only for the winner means running it inside the `computeIfAbsent` callback.
   - That callback spans two layers: the map is in `persistence`, the locks are in `application`. The port's shape has to allow for it.
   - `computeIfAbsent` can briefly block other keys in the same bin, so the callback must stay short, take no run lock, and not touch the idempotency map again.
5. **A repeated start also reads the run's status.** From slice 03 on, that run may be changing in another thread, so the read needs the run lock too, taken after `computeIfAbsent` returns. T-89 (slice 05) depends on this.
6. **Exact run ids in tests.** T-30 and T-38 expect `run-1` to `run-3`, but API test classes share one Spring context and so one counter. These tests need a fresh context per test, such as `@DirtiesContext`. All other tests must not assume an id.
7. **Lowercase statuses in JSON.** The API returns `running` and `in_progress`, and `domain` cannot use Jackson annotations (T-01). The mapping belongs in `api`, and slices 03 to 05 will reuse it.
8. **`Run` is mutable but stored by reference.** Design §3 says each `Run` is "a snapshot copy", which can mean the definition snapshot or a copy on load and save. With references, safety rests on the lock alone, and `save` does nothing in memory. The plan should say which is meant.
9. **Parts of `Run` with no use yet.** D-002 and design §2 ask for `version` and a precomputed reverse dependency map. No doc says when `version` changes. The map is first used in slice 05, so it could wait until then (YAGNI).
10. **`requestId` is not normalised.** No doc says whether it is trimmed. Using it exactly as sent matches how names are treated (D-037).

### Minor
- `docs/STATUS.md` still says slice 01 has an open PR and is tagged on merge. Git shows it merged (`d403e04`) and tagged `slice-01`. Correct this when slice 02 closes.
