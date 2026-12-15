---
slice: 03-claim
phase: plan
based_on: docs/features/03-claim/research.md
git_commit: 354b5db
date: 2026-12-15
status: approved
---

# Plan: 03-claim (claim runnable steps within one run)

## Overview
Workers can claim runnable steps of one run with `POST /runs/{runId}/claims`. Each run tracks readiness as it changes (`unmetDependencies` per step and a ready set sorted by `ClaimOrder`, D-054), and a claim takes the first `maxCount` steps of that set and applies T1 to each. On the way, the run's lock moves into the repository entry next to the run (D-057, `RunLocks` removed), `RunService` gets its single save-on-change method (D-051), the platform ownership rule becomes an ArchUnit test (D-056), and every claimed step writes one `step_transition` log line (NFR-14).

## Current state
- `domain/Run.java:11-57`: creates every step `pending` (lines 21-28), `status()` is always `RUNNING`, `summary()`. No readiness, no `claim`, no `version`.
- `domain/StepState.java:4-22`: package-private, getters only.
- `domain/RunRepository.java:7-24`: `createIfAbsent` and `findById`. No `save`, no `findLock`.
- `domain/IdRules.java`: `checkRequestId`, with `isMissing`, `isTooLong` and `MAX_LENGTH` 128.
- `domain/ErrorCode.java`: no `WORKER_ID_REQUIRED` or `INVALID_MAX_COUNT`.
- `persistence/InMemoryRunRepository.java:17-36`: `runsById` (`Run` values) and `runIdsByKey`; the run is put in `runsById` inside `computeIfAbsent`.
- `application/RunService.java`: `newRun` calls `locks.create` (superseded D-044); private read-only `withRunLock` uses `RunLocks.find`.
- `application/RunLocks.java`: to be removed. Used by `RunServiceLockTest` (lines 29, 38, 55) and `ConcurrentStartRunTest` (line 37).
- `api/RunController.java`: start and summary only. `api/StartRunRequest.java` is the pattern for an ignore-unknown request record.
- `api/GlobalErrorHandler.java:33-45`: the status table; `GlobalErrorHandlerTest` fails if an `ErrorCode` has no row.
- `ArchitectureTest.java`: T-01 and T-09. No ownership rule.
- No `step_transition` logging and no escaping helper exist.
- Baseline: 243 tests green (STATUS.md). The implement session re-runs them before Phase 1.

## What we're NOT doing
- Completion (T2, T3, T4), retries and blocking (T5): slice 04. `StepState` gets only the T1 method; the reverse dependency map is not built yet.
- Run status derived from steps: slice 05. `status()` stays `RUNNING`.
- No special case for a claim on a finished run. Its ready set is empty, so `Run.claim` returns `[]` with no status check (design §5, D-007, D-054). Slice 05 tests it with T-87.
- Claim from any run, `DispatchService`, `tryLock`, `runsWithRunnableSteps`, `tryClaim`, `lastServed`: slice 05b. T-54 only names `DispatchService` by name.
- The formal log tests (T-106, captured logs, a `workerId` with a line break end to end) and the randomized oracle test (T-104): slice 06. This slice builds the escaping and the oracle so they can be reused, with one basic test each.
- Body size limit (NFR-7), Micrometer counters (NFR-16), any `version` check or optimistic locking: not this slice.
- STATUS.md: left to `/close-slice`.

## Approach
`domain` gets `ClaimOrder` (a `Comparator<StepDefinition>`: priority descending, then `stepId` ascending with `String.compareTo`, the one home of R-3) and `ClaimedStep(stepId, attemptNumber)`. `StepState` gains `unmetDependencies` and `claim(workerId)` (T1), which throws `IllegalStateException` unless the step is `PENDING`. `Run`'s constructor sets each step's `unmetDependencies` to `dependencies().size()` (already de-duplicated, D-014) and puts the zero ones in a `TreeSet<StepDefinition>` sorted by `ClaimOrder` (design §2, §5). `Run.claim(workerId, maxCount)` checks its input first, then polls up to `maxCount` steps from the set and applies T1 to each, so it applies everything or throws before changing anything (state-machine §5). `Run.version` goes up by 1 once per call that changes something (proposed D-060). `RunRepository` gets `findLock` and `save`; `InMemoryRunRepository` stores a private `RunEntry(Run run, Lock lock)` created inside `createIfAbsent` (design §3, §4, D-057). `RunService.claim` checks in the proposed D-059 order (run exists, then `workerId`, then `maxCount`), then runs `Run.claim` through a new private `changeRun` that is `withRunLock` plus `repository.save` (D-051), then logs one line per claimed step through a package-private `TransitionLog` that escapes control characters (D-045, design §7). `api` gets `ClaimRequest`, `ClaimedStepResponse` and the endpoint.

## Phase 1: Decision entries D-059 and D-060
Docs only, done first so that the code that follows matches the docs. Only after the human approves this plan.

**Changes**
- `docs/decisions.md`: add D-059 and D-060 as written under "Decisions needed or made".
- D-059 affects: `docs/spec.md` §2.3 (add the check order line), `docs/test-plan.md` T-47 and T-48 (add the precedence inputs listed below), `docs/slices.md` 03-claim (add D-059 to the decision list), `docs/tradeoffs.md` (one row under "Running steps").
- D-060 affects: `docs/design.md` §2 (`version` rule in the `Run` row) and §8.1 (the optimistic alternative compares the version loaded), `docs/tradeoffs.md` (one row).
- Test-plan wording to add:
  - T-47: "blank `workerId` with `maxCount` 0 → `WORKER_ID_REQUIRED` (D-059)".
  - T-48: "unknown run with a blank `workerId` and `maxCount` 0 → still `404 RUN_NOT_FOUND` (D-059)".

**Tests first**
- None (docs only).

**Success criteria**
- [ ] `./mvnw test` green (243, unchanged)
- [ ] Every doc listed under **Affects** for D-059 and D-060 is updated in the same commit
- [ ] Commit `slice-03: decisions D-059 and D-060`

## Phase 2: The lock lives with the run, and the ownership rule
**Changes**
- `domain/RunRepository.java`: add
  - `Optional<Lock> findLock(String runId)`: never creates anything; empty for an unknown id.
  - `void save(Run run)`: "stores the changes made to a run loaded from this repository; call under its lock" (D-051).
- `persistence/InMemoryRunRepository.java`:
  - `runsById` becomes `ConcurrentMap<String, RunEntry> entriesById`, with a private `record RunEntry(Run run, Lock lock)`.
  - `createIfAbsent` puts `new RunEntry(run, new ReentrantLock())` in the same callback, before the key is published.
  - `findById` and `findLock` read the entry.
  - `save`: runs are stored by reference, so it only checks that an entry exists holding that same `Run` and throws `IllegalStateException` otherwise (a programming error, not a client error).
- `application/RunService.java`: drop the `RunLocks` field and constructor parameter; `newRun` no longer creates a lock; `withRunLock` takes the lock from `repository.findLock(runId)`.
- `application/RunLocks.java`: delete.
- `RunServiceLockTest`, `ConcurrentStartRunTest`: build `RunService` without `RunLocks`; `RunServiceLockTest` takes the lock with `repository.findLock(runId)` (it keeps a reference to its `InMemoryRunRepository`).
- `ArchitectureTest.java`: T-54 rules (D-056):
  - only `WorkflowService` depends on `WorkflowDefinitionRepository`, leaving out the port itself (and its nested types) and classes in `..persistence..`
  - the same for `RunService` and `RunRepository` (the port's nested `CreateResult` is left out with it)
  - no class with simple name `RunService` or `WorkflowService` depends on a class with simple name `DispatchService` (matched by name, because the class does not exist until 05b; the subject classes exist, so the rule is not an empty-set failure)

**Tests first**
- `persistence/InMemoryRunRepositoryTest` (new): T-48 (U, repository part): `findLock` and `findById` of an unknown id are empty, and stay empty after the call (nothing created). Supporting: a created run has a lock; `findLock` returns the same lock each time; `save` of a run the repository does not hold throws.
- `ArchitectureTest`: T-54 (three rule fields, `as("T-54 ...")`, as for T-01).
- Existing `RunServiceLockTest`, `ConcurrentStartRunTest` (T-35) keep passing on the new lock source.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `RunLocks` no longer exists; `grep -r RunLocks src` finds nothing
- [ ] T-35 run 3 times, green
- [ ] Commit `slice-03: lock stored with the run, ownership rule`

## Phase 3: Readiness and `Run.claim` in the domain
**Changes**
- `domain/ClaimOrder.java`: `public final class ClaimOrder implements Comparator<StepDefinition>` with a single shared instance (`ClaimOrder.INSTANCE`), priority descending then `stepId.compareTo`.
- `domain/ClaimedStep.java`: `public record ClaimedStep(String stepId, int attemptNumber)`.
- `domain/StepState.java`: `unmetDependencies` (set by the constructor), `int unmetDependencies()`, and `int claim(String workerId)`: requires `PENDING` (else `IllegalStateException`), sets `IN_PROGRESS`, `attemptCount += 1`, `lastWorkerId = workerId`, returns the new `attemptCount` (D-011, D-012).
- `domain/ErrorCode.java`: add `WORKER_ID_REQUIRED`, `INVALID_MAX_COUNT`.
- `api/GlobalErrorHandler.java`: add both rows, 400 each (needed now, or `GlobalErrorHandlerTest` fails).
- `domain/IdRules.java`: `public static void checkWorkerId(String workerId)`: missing → `WORKER_ID_REQUIRED`, too long → `ID_TOO_LONG` (D-045). Messages do not repeat the value (D-046).
- `domain/Run.java`:
  - Constructor: for each step, `new StepState(step.dependencies().size())`; steps with 0 go into `private final NavigableSet<StepDefinition> readySet = new TreeSet<>(ClaimOrder.INSTANCE)`.
  - `public static void checkMaxCount(Integer maxCount)`: `null` or `< 1` → `INVALID_MAX_COUNT` (R-5, D-039, no upper limit). It lives on `Run` because it is a rule of the claim, and gets no class of its own (YAGNI).
  - `public List<ClaimedStep> claim(String workerId, int maxCount)`: calls `IdRules.checkWorkerId` and `checkMaxCount` first, then `pollFirst()` up to `maxCount` times, applies `StepState.claim` to each and collects `ClaimedStep`s in order. Returns an unmodifiable list. Adds 1 to `version` if the list is not empty (D-060).
  - `public boolean hasRunnableSteps()`: `!readySet.isEmpty()` (D-054).
  - `public long version()`: starts at 0 (D-002).
  - Package-private, for the tests in `domain` only: `List<String> readyStepIds()` (in set order) and `int unmetDependencies(String stepId)`.

**Tests first**
- `domain/ReadinessOracle` (new, test code): the full scan from design §5: steps whose summary status is `pending` and whose dependencies are all `succeeded`, sorted by `ClaimOrder`; plus `assertInvariants(run)` for I-1 to I-3, I-6, I-7, I-10 and I-11 using the summary, the definition and the package-private accessors. Built for reuse by T-104.
- `domain/ClaimOrderTest` (new): T-41 (comparator: higher priority first, equal priority by `stepId`), T-50 (`a10`, `a2`, `B` → `B`, `a10`, `a2`).
- `domain/RunClaimTest` (new; `RunTest`'s `workflow(...)` helper is extended with priorities and dependencies, or copied into a small shared test helper):
  - T-40 first claim returns only steps with no dependencies
  - T-41 mixed and equal priorities come out priority desc, then `stepId` asc
  - T-42 `maxCount` smaller than runnable truncates; larger (including 500) returns fewer; nothing runnable while steps are in progress returns `[]`
  - T-43 the claimed step is `in_progress`, `attemptCount` 1, `lastWorkerId` set, `attemptNumber` 1
  - T-44 a second claim does not return `in_progress` steps
  - T-45 a step whose dependency has not succeeded is not returned
  - T-50 at run level: steps `a10`, `a2`, `B` at equal priority are claimed `B`, `a10`, `a2`
  - T-52 a new run's ready set is exactly the steps with no dependencies, and a draft listing one dependency twice gives `unmetDependencies` 1
  - T-53 claims of 1 until nothing is runnable: each claim removes its step from the ready set, the ready set equals the oracle and the invariants hold after every claim, and `hasRunnableSteps()` ends false
  - supporting (D-060): a claim that returns steps adds 1 to `version`; a claim that returns `[]` leaves it
  - supporting (state-machine §5): a blank `workerId` or `maxCount` 0 throws the right code and leaves the run unchanged (summary, ready set and version equal before and after)
- `domain/IdRulesTest`: supporting for T-47: `checkWorkerId` with `null`, blank, 128 characters (ok) and 129 characters.
- `domain/StepStateTest` (new, small): claiming a step that is not `PENDING` throws `IllegalStateException`.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `domain` still has no Spring import (T-01)
- [ ] Commit `slice-03: readiness and Run.claim`

## Phase 4: `RunService.claim`, save, log line, concurrency
**Changes**
- `application/RunService.java`:
  - `private <T> T changeRun(String runId, Function<Run, T> change)`: `withRunLock(runId, run -> { T result = change.apply(run); repository.save(run); return result; })`. The only way to change a run (D-051). Saves even when the claim returns `[]`; the version (D-060) tells a future adapter whether anything changed.
  - `public List<ClaimedStep> claim(String runId, String workerId, Integer maxCount)`, in the D-059 order:
    1. `repository.findLock(runId)`, empty → `RUN_NOT_FOUND` (nothing created)
    2. `IdRules.checkWorkerId(workerId)`
    3. `Run.checkMaxCount(maxCount)`
    4. `changeRun(runId, run -> run.claim(workerId, maxCount))`
    5. one log line per claimed step, after the lock is released
  - A `private static final Logger` (SLF4J).
- `application/TransitionLog.java` (new, package-private): `static String stepTransition(String runId, String stepId, String workerId, int attemptNumber, StepStatus from, StepStatus to)` returns `event=step_transition runId=… stepId=… workerId=… attemptNumber=… from=pending to=in_progress` (design §7). Statuses are written in lower case, as in the API. Each client value (`runId`, `stepId`, `workerId`) is escaped: `\` → `\\`, `\n` → `\n`, `\r` → `\r`, any other control character → `\uXXXX` (D-045). `RunService` logs the result at INFO. Building the line is a pure function, so it can be tested without capturing logs; T-106 later captures the real output.

**Tests first**
- `application/RunServiceClaimTest` (new, no Spring; built like `ConcurrentStartRunTest`):
  - T-48 (U, service part): unknown run → `RUN_NOT_FOUND`, and afterwards `findLock` and `findById` of that id are empty
  - D-059 order: unknown run with blank `workerId` and `maxCount` 0 → `RUN_NOT_FOUND`; known run with blank `workerId` and `maxCount` 0 → `WORKER_ID_REQUIRED`; 129-character `workerId` with `maxCount` 0 → `ID_TOO_LONG`
  - D-051: a recording `RunRepository` double (wraps an `InMemoryRunRepository` and counts `save` calls) sees exactly one `save` per claim, and none when the claim is rejected
  - the claim returns the steps in claim order and the summary shows them `in_progress`
- `application/ConcurrentClaimTest` (new): T-49: a run with 200 independent steps, 50 threads behind a `CountDownLatch` start gate each claim with `maxCount` 3 in a loop until they get `[]`; no `stepId` is returned twice and the total equals 200. `@RepeatedTest` (e.g. 20 rounds), and the class is run 3 times before the phase is done.
- `application/TransitionLogTest` (new): the line has all six fields in design §7's order; a `workerId` with `\n`, `\r` and `\u0007` comes out on one line with them escaped. Supporting test for NFR-14 and D-045; T-106 stays in slice 06.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest=ConcurrentClaimTest` green 3 times in a row
- [ ] Commit `slice-03: RunService.claim with save and step_transition log`

## Phase 5: `POST /runs/{runId}/claims`
**Changes**
- `api/ClaimRequest.java`: `@JsonIgnoreProperties(ignoreUnknown = true) record ClaimRequest(String workerId, Integer maxCount)`. `Integer`, so a missing or `null` value reaches the service as `null` and becomes `INVALID_MAX_COUNT`, not `MALFORMED_REQUEST`. Ignoring unknown fields lets the exercise's `runId` in the body through; the URL decides the run (D-038).
- `api/ClaimedStepResponse.java`: `record ClaimedStepResponse(String stepId, int attemptNumber)` with `static from(ClaimedStep)`.
- `api/RunController.java`: `@PostMapping("/runs/{runId}/claims") List<ClaimedStepResponse> claim(@PathVariable String runId, @RequestBody ClaimRequest request)`, 200 with a JSON array, possibly `[]` (spec §2.3).

**Tests first**
- `api/ClaimApiTest` (new; `@SpringBootTest` with MockMvc, built like `RunApiTest`, each test with its own workflow name):
  - T-46 `maxCount` missing, 0, -1 → `400 INVALID_MAX_COUNT`
  - T-47 blank `workerId` → `400 WORKER_ID_REQUIRED`; 129 characters → `400 ID_TOO_LONG`; blank `workerId` with `maxCount` 0 → `WORKER_ID_REQUIRED` (D-059)
  - T-48 (A) unknown run → `404 RUN_NOT_FOUND`, also with a blank `workerId` and `maxCount` 0 (D-059)
  - T-51 the exercise's example body with `runId` in it → 200 with the same claimed steps as the same body without it (two runs of one workflow, compared)
  - supporting: a successful claim returns `200 [ {"stepId": …, "attemptNumber": 1} ]` in claim order, and a second claim with nothing runnable returns `200 []`; a JSON `null` `workerId` → `WORKER_ID_REQUIRED`; `"maxCount": "2"` → `MALFORMED_REQUEST` (D-030, already global)

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `./mvnw spring-boot:run` and a manual `curl` of register → start → claim returns the expected array (noted in progress.md)
- [ ] Commit `slice-03: claim endpoint`

## Decisions needed or made
Both come from the human decisions recorded in research.md (2026-12-15). Proposed text, added to `decisions.md` in Phase 1 after this plan is approved:

- **D-059: A claim checks the run before its input**
  - Status: Active
  - Made in: 03-claim (research review)
  - Context: Spec §2.3 lists the claim errors but not which wins, for example for an unknown run with a blank `workerId`.
  - Decision: The run exists (`404 RUN_NOT_FOUND`) → `workerId` is present (`400 WORKER_ID_REQUIRED`) → `workerId` is not too long (`400 ID_TOO_LONG`) → `maxCount` is present and at least 1 (`400 INVALID_MAX_COUNT`). The first failure wins. The checks run before the run lock is taken. This matches D-017 and D-049. A body that cannot be parsed is still `400 MALFORMED_REQUEST` first.
  - Trade-off: One problem per request, and the answer reveals whether a run exists.
  - In production: Check authorization first.
  - Affects: spec.md §2.3, test-plan.md T-47 and T-48, slices.md (03-claim), tradeoffs.md
- **D-060: A run's version goes up once per change, inside the run**
  - Status: Active
  - Made in: 03-claim (research review)
  - Context: D-002 gives `Run` a `version` for later optimistic locking, but no doc says when it changes.
  - Decision: Each `Run` method that changes state adds 1 to `version` once per call, and only if it changed something. A claim that returns `[]` leaves it unchanged. `RunService` never sets it. A database adapter remembers the version it loaded and compares against that when it writes.
  - Trade-off: Each new changing method must remember to bump the version; a test per method checks it. The version has no reader in the in-memory service.
  - In production: `UPDATE workflow_run SET version = ? WHERE run_id = ? AND version = ?` with the loaded version, or ignored when the row lock (design §8.1) is used.
  - Affects: design.md §2 and §8.1, tradeoffs.md

No other new decisions. The log escaping helper (human decision 4) is covered by D-045, and the finished-run case (human decision 1) needs none.

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-40 | 3 | `domain/RunClaimTest` |
| T-41 | 3 | `domain/ClaimOrderTest`, `domain/RunClaimTest` |
| T-42 | 3 | `domain/RunClaimTest` |
| T-43 | 3 | `domain/RunClaimTest` |
| T-44 | 3 | `domain/RunClaimTest` |
| T-45 | 3 | `domain/RunClaimTest` |
| T-46 | 5 | `api/ClaimApiTest` |
| T-47 | 5 (unit support in 3) | `api/ClaimApiTest` (`domain/IdRulesTest` supporting) |
| T-48 | 2, 4, 5 | `persistence/InMemoryRunRepositoryTest`, `application/RunServiceClaimTest` (U); `api/ClaimApiTest` (A) |
| T-49 | 4 | `application/ConcurrentClaimTest` |
| T-50 | 3 | `domain/ClaimOrderTest`, `domain/RunClaimTest` |
| T-51 | 5 | `api/ClaimApiTest` |
| T-52 | 3 | `domain/RunClaimTest` |
| T-53 | 3 | `domain/RunClaimTest` (with `ReadinessOracle`) |
| T-54 | 2 | `ArchitectureTest` |
