---
slice: 02-start-run
phase: plan
based_on: docs/features/02-start-run/research.md
git_commit: b3cc875
date: 2026-12-14
status: approved
---

# Plan: 02-start-run (start run and run summary)

## Overview
This slice lets a client start a run with `POST /workflows/{workflowName}/runs` and read it with `GET /runs/{runId}`. Starting is idempotent by `(workflowName, requestId)`, even when duplicates arrive at the same moment. It also puts in place the `Run` aggregate and the lock per run that slices 03 to 05 build on.

## Current state
- Definitions are stored, immutable, and readable through `WorkflowService.getWorkflow`, which already throws `WORKFLOW_NOT_FOUND` (`application/WorkflowService.java:31-35`).
- The error model, strict JSON and JSON-only responses apply to every endpoint (research.md, "Reused as is").
- The blank check and the 128 limit are private to `domain/DefinitionValidator.java:20` and `:174-176`.
- Nothing about runs exists. 105 tests are green. Run Maven as `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`.

## What we're NOT doing
- No claim, no complete, no real run status (slices.md "Not doing"). `Run.status()` always returns `running` until slice 05.
- No step transitions, so no `step_transition` log lines (NFR-14 starts with T1 in slice 03).
- No `ClaimSelector`, and no `workerId` check. Slice 03 adds the latter next to the `requestId` check.
- Left out until something uses them (see "Also approved" below): `RunRepository.save` and `Run.version` (slice 03), and the reverse dependency map (slice 05).
- No listing, cancelling or removing of runs (spec §7).

## Approach
This follows design §2 to §4.

```
RunController ─ POST ─▶ RunService.startRun(workflowName, requestId)
                          ├─ WorkflowService.getWorkflow         → 404 WORKFLOW_NOT_FOUND
                          ├─ IdRules.checkRequestId              → 400 REQUEST_ID_REQUIRED, ID_TOO_LONG
                          ├─ RunRepository.createIfAbsent(workflowName, requestId, newRun)
                          │     newRun, for the winner only: next id → create lock → new Run
                          └─ withRunLock(runId): read the status
RunController ─ GET ──▶ RunService.getSummary(runId)
                          └─ withRunLock(runId): Run.summary()   → 404 RUN_NOT_FOUND
```

| Package | New classes |
|---|---|
| `domain` | `StepStatus`, `RunStatus`, `StepState` (package-private), `Run`, `RunSummary`, `IdRules`, `RunRepository` (port) |
| `application` | `RunService`, `StartedRun`, `RunLocks` (package-private), `RunIdGenerator` (package-private) |
| `persistence` | `InMemoryRunRepository` |
| `api` | `RunController`, `StartRunRequest`, `StartRunResponse`, `RunSummaryResponse`, `StatusNames` |

**Order inside a start (research risk 4).** The repository runs `newRun` inside `computeIfAbsent` on the idempotency map. So the order is always: id, lock, run stored, idempotency entry published. A request that loses the race waits for the winner, then gets a `runId` whose run and lock already exist. Losers use up no id and leave no lock behind.

**Lock order.** `newRun` takes no run lock and does not touch the idempotency map. `withRunLock` starts only after `createIfAbsent` has returned. A thread therefore never holds both, and they cannot deadlock.

## Phase 1: Run aggregate and the requestId rule
**Changes**
- `domain/StepStatus.java`: `PENDING, IN_PROGRESS, SUCCEEDED, FAILED, BLOCKED`. `domain/RunStatus.java`: `RUNNING, SUCCEEDED, FAILED`.
- `domain/StepState.java` (package-private): `status`, `attemptCount`, `lastWorkerId`. Starts as `PENDING`, 0, `null`. Getters only; slice 03 adds the first transition.
- `domain/Run.java`: `Run(String runId, String requestId, WorkflowDefinition definition)`.
  - Keeps the definition reference as its snapshot. It is immutable, so no copy is needed (I-9).
  - Step states in a `TreeMap` by `stepId`, whose natural order is the `String.compareTo` order the summary needs.
  - `runId()`, `requestId()`, `workflowName()` (read from the definition), `status()`, `summary()`.
- `domain/RunSummary.java`: record `(String runId, String workflowName, RunStatus runStatus, List<Step> steps)`, with nested record `Step(String stepId, StepStatus status, int attemptCount, String lastWorkerId)`. `List.copyOf(steps)`. No `StepState` leaves the aggregate.
- `domain/IdRules.java`: the one home of the blank and length rules for ids.
  - Package-private: `MAX_LENGTH = 128`, `isMissing(value)`, `isTooLong(value)`. `DefinitionValidator` uses these and drops its own copies. Its behaviour does not change.
  - Public: `static void checkRequestId(String requestId)` throws `REQUEST_ID_REQUIRED`, then `ID_TOO_LONG`. Messages do not repeat the value (D-046).
- `domain/ErrorCode.java`: add `REQUEST_ID_REQUIRED`, `ID_TOO_LONG`, `RUN_NOT_FOUND`. `api/GlobalErrorHandler.java`: 400, 400, 404.

**Tests first**
- `domain/RunTest`: T-36 (unit part). The definition lists its steps out of order and includes an upper-case id (`b`, `a`, `B`), so the expected order is `B`, `a`, `b`. Build it through `DefinitionValidator`. Supporting: `status()` is `RUNNING`, and the summary's steps are unmodifiable.
- `domain/IdRulesTest` (supporting T-33): `null`, `""`, `"  "`, 129 characters, 129 spaces (blank wins), and 128 characters (accepted).
- `DefinitionValidatorTest` stays unchanged and proves the `IdRules` refactor is safe. `GlobalErrorHandlerTest` covers the new statuses by itself.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] The number 128 and the blank check each appear once in `src/main`

## Phase 2: Storage, locks and idempotent start
**Changes**
- `domain/RunRepository.java` (port):
  - `CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun)`, with nested record `CreateResult(String runId, boolean created)`. Its Javadoc states the contract: atomic per pair; `newRun` is called at most once, and only if the pair is new; the run can be found by id before its `runId` is returned to anyone.
  - `Optional<Run> findById(String runId)`.
- `persistence/InMemoryRunRepository.java`: two `ConcurrentHashMap`s (design §3) and a private record `IdempotencyKey(workflowName, requestId)`.

```java
AtomicBoolean created = new AtomicBoolean();
String runId = runIdsByKey.computeIfAbsent(new IdempotencyKey(workflowName, requestId), key -> {
    Run run = newRun.get();
    runsById.put(run.runId(), run); // before the key is published
    created.set(true);
    return run.runId();
});
return new CreateResult(runId, created.get());
```

- `application/RunIdGenerator.java`: `next()` returns `run-N` from an `AtomicLong`, starting at 1 (D-015). A class and not an interface; it is the piece a database sequence replaces.
- `application/RunLocks.java`: `create(runId)`, and `Optional<Lock> find(runId)`, which never creates one (D-044).
- `application/StartedRun.java`: record `(String runId, String workflowName, RunStatus runStatus, boolean created)`.
- `application/RunService.java`:
  - `startRun(workflowName, requestId)`, in the D-049 order shown above.
  - `private <T> T withRunLock(String runId, Function<Run, T> operation)`: find the lock (none → `RUN_NOT_FOUND`) → lock → `findById` (none → `RUN_NOT_FOUND`) → operation → unlock in `finally`. It does not save (D-051).
  - The status of a repeated start is read under the run lock, because from slice 03 on another thread may be changing that run (research risk 5). A new run takes the same path.

**Tests first**
- `application/ConcurrentStartRunTest`: plain JUnit, no Spring. Each test builds its own service from the real in-memory classes, so ids start at `run-1`. Uses the start gate from `ConcurrentRegistrationTest`, and `@RepeatedTest` because one round is cheap.
  - T-35: 20 threads start the same pair. All get `run-1`, and exactly one has `created = true`. The next new pair gets `run-2`, which proves the losers used up no ids.
  - Supporting: 20 threads start 20 different pairs. The ids are exactly `run-1` to `run-20`.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `ConcurrentStartRunTest` green 3 times in a row
- [ ] T-35 shown to fail when `computeIfAbsent` is replaced by a `get` followed by a `put` (not committed)

## Phase 3: POST /workflows/{workflowName}/runs
**Changes**
- `api/StartRunRequest.java`: `@JsonIgnoreProperties(ignoreUnknown = true) record StartRunRequest(String requestId)` (D-038).
- `api/StatusNames.java`: turns a `RunStatus` or `StepStatus` into its JSON name (`in_progress`), using `Locale.ROOT`. It lives here because `domain` may not use Jackson annotations (T-01). Slices 03 to 05 reuse it.
- `api/StartRunResponse.java`: record `(String runId, String workflowName, String runStatus)` with a static `from(StartedRun)`.
- `api/RunController.java`: `201` with `Location: /runs/{runId}` when created, else `200` without it (D-050).

**Tests first**
- `api/RunIdSequenceTest`: T-30 (exact `run-1`, body and `Location`) and T-38. Uses `@DirtiesContext(classMode = BEFORE_EACH_TEST_METHOD)`, so each test has its own id counter. It is the only class that expects exact ids over HTTP, so the cost stays at two extra context starts.
- `api/RunApiTest`: shared context, a workflow name per test, no fixed ids.
  - T-30 (second case: the exercise's body with `workflowName` in it; also with a different name there, where the URL wins), T-31, T-32, T-33, T-34.
  - T-34 covers an unknown workflow with a valid, a blank and a 129-character `requestId`.
  - Supporting: `requestId` as a number, a repeated `requestId` field, and broken JSON for an unknown workflow are all `400 MALFORMED_REQUEST` (D-030, D-048, D-049).
  - T-32 also covers `"r1"` and `" r1"`, which start two runs (D-052).
- `api/StatusNamesTest` (supporting): the exact JSON name of every status.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Error messages repeat neither the `requestId` nor the workflow name (D-046)

## Phase 4: GET /runs/{runId}
**Changes**
- `application/RunService.java`: `RunSummary getSummary(String runId)`, through `withRunLock`.
- `api/RunSummaryResponse.java`: record with a nested `Step`, mapped with a static `from(RunSummary)`. `lastWorkerId` is written as `null`, not left out.
- `api/RunController.java`: `GET /runs/{runId}`.

**Tests first**
- `api/RunApiTest`: T-36 (API part: whole body compared in strict mode, which covers field names, step order and the explicit `null`), T-37. T-36 reads the URL from the `Location` header of the start, so that link is tested too.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] The service runs, and the exercise's example start request followed by the summary works with `curl`

## Decisions needed or made
Approved by the human on 2026-12-14. Both decisions are in `decisions.md`, and the docs they affect are updated. The entries there are the final wording.

1. **D-051: How a run is loaded, changed and saved** (recommended)
   - Why: design §4 says `withRunLock` always ends with `repository.save`, but the summary and a repeated start also use it and change nothing. Design §3 says each `Run` is "a snapshot copy", which can be read as "copied on every load".
   - Decision: `withRunLock` does lock → load → operation → unlock. Slice 03 adds one method on top of it for changes, which also saves. Claim and complete must use that one, so no caller has to remember to save. The repository stores runs by reference, and the run lock is what makes that safe. The snapshot in design §3 is the definition.
   - Gives up: a forgotten save would go unnoticed in memory. The single change method is the protection.
   - In production: reads become plain queries, and only changes write.
   - Affects: design.md §3 and §4, slices.md (03-claim), tradeoffs.md.
   - Alternative: save always. This matches design §4 as written and needs no decision, but every summary would become a database write later.

2. **D-052: `requestId` is used exactly as sent** (recommended)
   - Why: no doc says whether it is trimmed. This matches names (D-037).
   - Decision: no trimming and no case folding. `"r1"` and `" r1"` are different requests.
   - Gives up: a client that adds a stray space on a retry starts a second run.
   - In production: no change needed.
   - Affects: spec.md §2.2, test-plan.md T-32, slices.md (02-start-run), tradeoffs.md.

**Also approved, no decision entry needed:** three parts of `Run` and its storage in design §2 to §4 have no use in this slice. The plan adds each with its first use.
- `save` and `version` (D-002) in slice 03, with the first change to a run. That slice's plan must say when `version` goes up.
- The reverse dependency map in slice 05, with blocking.

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-30 | 3 | `RunIdSequenceTest` (exact id), `RunApiTest` (`workflowName` in the body) |
| T-31 | 3 | `RunApiTest` |
| T-32 | 3 | `RunApiTest` |
| T-33 | 1, 3 | `RunApiTest`, supported by `IdRulesTest` |
| T-34 | 3 | `RunApiTest` |
| T-35 | 2 | `ConcurrentStartRunTest` |
| T-36 | 1 (U), 4 (A) | `RunTest`, `RunApiTest` |
| T-37 | 4 | `RunApiTest` |
| T-38 | 3 | `RunIdSequenceTest` |
