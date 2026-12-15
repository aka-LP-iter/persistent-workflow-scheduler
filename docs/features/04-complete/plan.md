---
slice: 04-complete
phase: plan
based_on: docs/features/04-complete/research.md
git_commit: d964a24
date: 2026-12-15
status: approved
---

# Plan: 04-complete (complete step attempt and retries)

## Overview
Workers report the result of the attempt they claimed with `POST /runs/{runId}/steps/{stepId}/completions`. `Run.complete` applies the D-017 checks, then T2 (success: dependents' `unmetDependencies` go down, and a dependent at 0 joins the ready set), T3 (fail with attempts left: back to `pending` and into the ready set at once, D-010) or T4 (fail on the last attempt: `failed`). The response is `{runId, stepId, stepStatus, attemptCount, runStatus}` (D-023), and each completion writes one `step_transition` log line. Blocking (T5) and the derived run status stay in slice 05.

## Current state
From research.md (commit `2bccb34`, unchanged since):
- `domain/Run.java:29-41`: constructor sets each step's `unmetDependencies` and fills the ready set. No reverse dependency map, no step-id → definition lookup.
- `domain/Run.java:56-70`: `claim` checks input, changes, then `version++` only if something changed. The model for `complete`.
- `domain/Run.java:95-97`: `status()` always `RUNNING`.
- `domain/StepState.java:12-47`: `StepState(int unmetDependencies)`, only the T1 method `claim`, with an `IllegalStateException` guard.
- `domain/ErrorCode.java:9-18`: no completion codes.
- `application/RunService.java:59-73`: `claim` = run-exists check via `findLock`, input checks, `changeRun`, then log lines after the lock is released (comment at `:67`).
- `application/RunService.java:80-86`: `changeRun`, the only saving path (D-051).
- `application/TransitionLog.java:17`: builds the line; reused as is.
- `api/RunController.java:36-41`, `api/ClaimRequest.java`: the pattern for the new endpoint and request record.
- `api/GlobalErrorHandler.java:33-47`: the status table; `GlobalErrorHandlerTest` fails if a code has no row.
- Tests: `ReadinessOracle.assertInvariants` (I-1 to I-3, I-6, I-7, I-10, I-11; package-private in `domain`), `TestWorkflows.step` (always `maxAttempts` 3), `RunClaimTest`, `RunServiceClaimTest`, `ConcurrentClaimTest`, `ClaimApiTest` as models.
- Baseline: 340 tests green (STATUS.md). The implement session re-runs them before Phase 1.

## What we're NOT doing
- Blocking dependents (T5) and the derived run status: slice 05. After a final failure (T4) the step's dependents stay `pending` with their `unmetDependencies` unchanged, out of the ready set, so I-5 does not hold yet and such a run never finishes. `status()` stays `RUNNING`, so every completion response says `"runStatus": "running"`, even when every step has succeeded.
- No test asserts I-5 or I-8. No test in this slice expects a run to finish after a final failure with dependents.
- Idempotent completions (D-019): a repeated completion is `409 STEP_NOT_IN_PROGRESS`.
- Claim from any run (05b), formal log capture tests (T-106) and the randomized oracle test (T-104): slice 06.
- Leases, timeouts, manual retries (design §8.4), Micrometer counters (NFR-16), body size limit (NFR-7).
- No validation of the URL's `stepId` beyond "exists in the run": an unknown or overlong one is `404 STEP_NOT_FOUND` after the input checks.
- STATUS.md and the GitHub issue for log order: left to `/close-slice`.

## Approach
`StepState` keeps its `StepDefinition` (so it knows `maxAttempts`, and `Run` can find a step's definition to put it back in the ready set) and gains one method per transition, each with a status guard (design §2): `succeed()` (T2), `retry()` (T3, needs attempts left), `fail()` (T4, needs none left), and `dependencySucceeded()` (lowers `unmetDependencies`, returns the new count). `Run` builds an unmodifiable reverse dependency map (`stepId` → dependents' `stepId`s) in its constructor (design §2). A new domain enum `CompletionResult { SUCCESS, FAIL }` parses the request's string exactly (`success` / `fail`, case-sensitive; anything else, including missing, is `INVALID_RESULT`). `Run.checkAttemptNumber(Integer)` is a static input check like `checkMaxCount`. `Run.complete(stepId, workerId, attemptNumber, result)` re-checks its input, then D-017 checks 3 to 6 (`STEP_NOT_FOUND`, `STEP_NOT_IN_PROGRESS`, `WORKER_MISMATCH`, `ATTEMPT_MISMATCH`), all before the first change, then applies T2, T3 or T4 and updates the ready set (design §5 "Readiness", "Complete"), adds 1 to `version` (D-060), and returns a `CompletionOutcome(stepId, stepStatus, attemptCount, runStatus)`. The T4 branch is where slice 05 adds T5. `RunService.complete` checks in the D-017 order (run exists via `findLock`, then `workerId`, attempt number, result, all before the lock, as D-059 does for the claim), then calls `changeRun`. Log lines are written under the lock, right after the save (proposed D-061, which also moves the claim's log lines there). `api` gets `CompleteRequest`, `CompletionResponse` and the endpoint.

## Phase 1: Decision entry D-061
Docs only, after the human approves this plan and picks an option for D-061 (see "Decisions needed or made").

**Changes**
- `docs/decisions.md`: add D-061 as approved.
- `docs/design.md` §4: the change method logs the transition lines after the save, before the unlock. §7: add the order rule ("lines of one run are in the order its changes were applied").
- `docs/spec.md` NFR-14: add "in the order the changes were applied to the run (D-061)".
- `docs/tradeoffs.md`: one row under "Running steps".
- `docs/slices.md` 04-complete: add D-061 to the decision list.

**Tests first**
- None (docs only).

**Success criteria**
- [ ] `./mvnw test` green (340, unchanged)
- [ ] Every doc under D-061's **Affects** updated in the same commit
- [ ] Commit `slice-04: decision D-061`

## Phase 2: Completion in the domain
**Changes**
- `domain/StepState.java`:
  - Constructor `StepState(StepDefinition definition)`: `unmetDependencies = definition.dependencies().size()` (already distinct, D-014). `StepDefinition definition()` accessor.
  - `void succeed()`: T2. Requires `IN_PROGRESS`.
  - `void retry()`: T3. Requires `IN_PROGRESS` and `attemptCount < maxAttempts` (keeps I-3). Back to `PENDING`; `attemptCount` and `lastWorkerId` stay.
  - `void fail()`: T4. Requires `IN_PROGRESS` and `attemptCount == maxAttempts`.
  - `boolean hasAttemptsLeft()`: `attemptCount < maxAttempts` (R-4).
  - `int dependencySucceeded()`: requires `unmetDependencies > 0` and status `PENDING` (a dependent of an `in_progress` step is always `pending`, I-4; slice 05 widens the guard to `BLOCKED`). Returns the new count.
  - Each guard throws `IllegalStateException`, like `claim`; `Run` never asks for a wrong transition.
- `domain/CompletionResult.java` (new): `public enum CompletionResult { SUCCESS, FAIL }` with `static CompletionResult parse(String value)`: exactly `"success"` or `"fail"`, else `DomainException(INVALID_RESULT, "result must be success or fail")`; the message does not repeat the value (D-046).
- `domain/CompletionOutcome.java` (new): `public record CompletionOutcome(String stepId, StepStatus stepStatus, int attemptCount, RunStatus runStatus)`.
- `domain/ErrorCode.java`: add `INVALID_ATTEMPT_NUMBER`, `INVALID_RESULT`, `STEP_NOT_FOUND`, `STEP_NOT_IN_PROGRESS`, `WORKER_MISMATCH`, `ATTEMPT_MISMATCH`.
- `api/GlobalErrorHandler.java`: their rows (400, 400, 404, 409, 409, 409; spec §4.2). Needed now, or `GlobalErrorHandlerTest` fails.
- `domain/Run.java`:
  - Constructor: `new StepState(step)`; build `private final Map<String, List<String>> dependentsByStepId` (every step present, lists unmodifiable, in definition order).
  - `public static void checkAttemptNumber(Integer attemptNumber)`: `null` or `< 1` → `INVALID_ATTEMPT_NUMBER`.
  - `public CompletionOutcome complete(String stepId, String workerId, int attemptNumber, CompletionResult result)`:
    1. `IdRules.checkWorkerId(workerId)`, `checkAttemptNumber(attemptNumber)`, `requireNonNull(result)` (same all-or-nothing guarantee as `claim`)
    2. no state for `stepId` → `STEP_NOT_FOUND` ("No step has this id in the run", D-046)
    3. not `IN_PROGRESS` → `STEP_NOT_IN_PROGRESS` (also covers D-019)
    4. `!workerId.equals(lastWorkerId)` → `WORKER_MISMATCH` (exact match, as D-052 does for `requestId`)
    5. `attemptNumber != attemptCount` → `ATTEMPT_MISMATCH` (older or newer)
    6. `SUCCESS` → `succeed()`, then for each dependent `dependencySucceeded()`, and add it to the ready set at 0
    7. `FAIL` with attempts left → `retry()`, add the step's definition back to the ready set
    8. `FAIL` with none left → `fail()`; ready set unchanged. Comment: "T5 (block dependents) goes here in slice 05"
    9. `version++`; return the outcome with `status()`
- `src/test/.../domain/TestWorkflows.java`: `step(stepId, priority, maxAttempts, dependencies...)` overload (name it `stepWithAttempts` if the overload is ambiguous with varargs).
- `src/test/.../domain/ReadinessOracle.java`: add I-4 (`in_progress` or `succeeded` ⇒ every dependency `succeeded`) to `assertInvariants`. I-5 stays out until slice 05.

**Tests first**
- `domain/RunCompleteTest` (new). After every operation in each test: `ReadinessOracle.assertInvariants`.
  - T-60 `success` → `succeeded`; its only-dependency dependents join the ready set and are claimable
  - T-61 `fail` with attempts left → `pending`, in the ready set; a claim by `w2` gives `attemptNumber` 2 and `lastWorkerId` `w2`
  - T-62 `maxAttempts` 3: claim and fail three times → `failed`, not in the ready set; its dependent stays `pending`, `unmetDependencies` unchanged (documents the slice 05 gap)
  - T-63 `maxAttempts` 1 and `fail` → `failed` at once
  - T-64 (U) complete a `pending` step; a `succeeded` step; the same completion twice → `STEP_NOT_IN_PROGRESS`
  - T-65 (U) wrong `workerId` → `WORKER_MISMATCH`
  - T-66 (U) `w1` fails attempt 1, `w1` claims attempt 2, then completes with `attemptNumber` 1 → `ATTEMPT_MISMATCH` (same worker, so check 5 passes and check 6 is reached). Supporting: `attemptNumber` 3 on attempt 2 → `ATTEMPT_MISMATCH`
  - T-74 d depends on b and c; after b succeeds, d not ready with `unmetDependencies` 1; after c, d ready with 0
  - T-75 a priority-9 step fails with attempts left while a priority-5 step is ready → the ready set is `[p9, p5]` and a claim of 1 returns the priority-9 step
  - supporting: unknown `stepId` → `STEP_NOT_FOUND`
  - supporting (D-060): a completion adds 1 to `version`, for each of T2, T3, T4
  - supporting (state-machine §5): each rejected completion (blank `workerId`, attempt 0, each of the four codes above) leaves summary, ready set, counters and `version` unchanged
  - supporting: a completion's outcome has the new `stepStatus`, the `attemptCount` and `runStatus` `RUNNING`
- `domain/CompletionResultTest` (new): `"success"`, `"fail"` parse; `"done"`, `"SUCCESS"`, `"Fail"`, `""`, `null` → `INVALID_RESULT`. Supporting for T-67.
- `domain/StepStateTest`: constructor change; `succeed`, `retry`, `fail`, `dependencySucceeded` each throw `IllegalStateException` from a wrong status (and `retry` with no attempts left, `fail` with some left, `dependencySucceeded` at 0), changing nothing.
- `domain/RunTest`, `RunClaimTest`: still green (only the `StepState` constructor moves).

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `domain` has no Spring import (T-01)
- [ ] Commit `slice-04: Run.complete with T2, T3 and T4`

## Phase 3: `RunService.complete`, log lines, concurrency
**Changes**
- `application/RunService.java`:
  - `changeRun(String runId, Function<Run, T> change, Function<T, List<String>> logLines)`: under the lock, apply the change, save, then log each line at INFO, then unlock (D-061, option A). Still the only way to change a run (D-051).
  - `claim`: passes its log lines to `changeRun` instead of logging after it; the comment at `:67` goes.
  - `public CompletionOutcome complete(String runId, String stepId, String workerId, Integer attemptNumber, String result)`, in D-017 order, all before the lock:
    1. `repository.findLock(runId)` empty → `RUN_NOT_FOUND`
    2. `IdRules.checkWorkerId(workerId)` (`WORKER_ID_REQUIRED`, then `ID_TOO_LONG`)
    3. `Run.checkAttemptNumber(attemptNumber)`
    4. `CompletionResult.parse(result)`
    5. `changeRun(runId, run -> run.complete(stepId, workerId, attemptNumber, parsed), outcome -> List.of(TransitionLog.stepTransition(runId, stepId, workerId, attemptNumber, IN_PROGRESS, outcome.stepStatus())))`
  - The order inside check 2 follows the order spec §2.4 lists the codes in.
  - If the human picks D-061 option B instead: `changeRun` is unchanged, `complete` logs after the lock like `claim`, and design §7 documents that lines of one step are ordered by `attemptNumber`, not by time.

**Tests first**
- `application/RunServiceCompleteTest` (new, no Spring, built like `RunServiceClaimTest` with its recording repository):
  - unknown run → `RUN_NOT_FOUND`, nothing created; also with blank `workerId`, `attemptNumber` 0 and result `"done"` (T-70, first pair, service level)
  - check 2 order: blank `workerId` + `attemptNumber` 0 → `WORKER_ID_REQUIRED`; 129-character `workerId` + `attemptNumber` 0 → `ID_TOO_LONG`; `attemptNumber` 0 + `"done"` → `INVALID_ATTEMPT_NUMBER`
  - D-051: exactly one `save` per accepted completion; none for a rejected one (input check or domain check)
  - the outcome matches the summary afterwards
- `application/RunServiceLogTest` (new, small) only if D-061 option A: a recording log appender (Logback `ListAppender` on `RunService`'s logger) shows one line per transition for a claim and a completion, each written before the call returns. If capturing logs here is more than a few lines, drop this test and leave it to T-106 (slice 06); note it in progress.md.
- `application/ConcurrentCompleteTest` (new): T-72.
  - Definition: 20 roots, 20 middle steps each depending on two roots, 20 leaves each depending on two middle steps; `maxAttempts` 3.
  - 8 worker threads behind a `CountDownLatch` start gate. Each loops: claim with `maxCount` 2; complete each claimed step as its own worker with the claimed `attemptNumber`: `fail` when `attemptNumber` is 1 and the step's index is even, else `success`. So no step fails its last attempt, and the run drains (no final failures, so the T5 gap is not reached). The loop ends when a summary shows every step `succeeded` (with a timeout).
  - An observer thread reads `getSummary` in a loop meanwhile and checks I-1 to I-7 on each summary (a summary-based check in the test: I-1 to I-4, I-6, I-7 from the summary and the definition; I-5 holds because nothing is `failed` or `blocked`).
  - At the end: no completion was rejected; every step `succeeded`; each step's `attemptCount` equals the number of times it was claimed (counted per step in a `ConcurrentHashMap`); the even-index steps have `attemptCount` 2 (no lost update).
  - `@RepeatedTest(20)`; the class is run 3 times before the phase is done.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest=ConcurrentCompleteTest` green 3 times in a row
- [ ] `ConcurrentClaimTest` (T-49) still green 3 times (its logging moved under the lock)
- [ ] Commit `slice-04: RunService.complete, log lines under the lock`

## Phase 4: `POST /runs/{runId}/steps/{stepId}/completions`
**Changes**
- `api/CompleteRequest.java`: `@JsonIgnoreProperties(ignoreUnknown = true) record CompleteRequest(String workerId, Integer attemptNumber, String result)`. `Integer`, so a missing or `null` value becomes `INVALID_ATTEMPT_NUMBER`; `String`, so `"done"` becomes `INVALID_RESULT` and not `MALFORMED_REQUEST`. `"attemptNumber": "1"`, `1.0` or `"result": 1` stay `MALFORMED_REQUEST` (D-030, already global). The URL's `runId` and `stepId` win over any in the body (D-038).
- `api/CompletionResponse.java`: `record CompletionResponse(String runId, String stepId, String stepStatus, int attemptCount, String runStatus)` with `static from(String runId, CompletionOutcome)`, statuses through `StatusNames`.
- `api/RunController.java`: `@PostMapping("/runs/{runId}/steps/{stepId}/completions") CompletionResponse complete(@PathVariable String runId, @PathVariable String stepId, @RequestBody CompleteRequest request)`, 200. Class comment adds §2.4.

**Tests first**
- `api/CompleteApiTest` (new; `@SpringBootTest` with MockMvc like `ClaimApiTest`, each test with its own workflow name):
  - T-64 (A) completing a `pending` step; a `succeeded` step; the same completion twice → `409 STEP_NOT_IN_PROGRESS`
  - T-65 (A) wrong `workerId` → `409 WORKER_MISMATCH`
  - T-66 (A) old `attemptNumber` after the same worker claimed the retry → `409 ATTEMPT_MISMATCH`
  - T-67 `result` `"done"` → `400 INVALID_RESULT`; supporting: `"SUCCESS"`, missing, `null` → `INVALID_RESULT`; `"result": 1` → `MALFORMED_REQUEST`
  - T-68 `attemptNumber` missing; 0 → `400 INVALID_ATTEMPT_NUMBER`; supporting: -1, `null` → same; `"1"` → `MALFORMED_REQUEST`
  - T-69 unknown `stepId` → `404 STEP_NOT_FOUND`
  - T-70 the four pairs: unknown run + bad input → `404 RUN_NOT_FOUND`; bad input + unknown step → 400; not in progress + wrong worker → `STEP_NOT_IN_PROGRESS`; wrong worker + wrong attempt → `WORKER_MISMATCH`
  - T-71 response body for success (`succeeded`, 1), fail with retries (`pending`, 1) and final fail (`failed`, 1 with `maxAttempts` 1): exactly the five fields, `runStatus` `running`
  - T-73 the exercise's completion body with `runId` and `stepId` in it → 200, same response as without them; a body `stepId` that differs from the URL's is ignored (the URL's step completes); `workerId` of 129 characters → `400 ID_TOO_LONG`
  - supporting: blank `workerId` → `400 WORKER_ID_REQUIRED`; the error bodies use the standard error shape

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `./mvnw spring-boot:run` and a manual `curl` of register → start → claim → complete (fail) → claim → complete (success) gives the expected bodies (noted in progress.md)
- [ ] Commit `slice-04: completion endpoint`

## Decisions needed or made
- **D-061: Transition log lines are written under the run lock** (option A approved by the human, 2026-12-15). Resolves the open issue from slice 03 (GitHub issue labelled `deferred`).
  - Status: Active
  - Made in: 04-complete (plan)
  - Context: Claim lines are logged after the lock is released, so a failed completion (T3) and an immediate re-claim by another thread can be logged in reverse order. NFR-14 does not say anything about order.
  - Decision (option A): The change method logs the `step_transition` lines after the save and before the unlock, for claims and completions. So the lines of one run appear in the order its changes were applied.
  - Trade-off: Writing the log line holds the run lock a little longer. Only that run waits, and a line is microseconds with the default console appender.
  - In production: The audit history is the `step_attempt` table or event log written in the same transaction (design §8.3); log lines are for operators and may use an async appender.
  - Affects: design.md §4 and §7, spec.md NFR-14, tradeoffs.md, slices.md (04-complete)
  - Option B (not recommended): keep logging after the lock and document in design §7 that lines of one step are ordered by `attemptNumber` and transition, not by time. Nothing is held longer, but readers must re-order lines, and a T3 line can appear after the next claim's line.
- No other new decision. These follow from existing docs and are only stated in the plan:
  - Completion input checks run before the lock, as for the claim (D-059). Same result either way, since runs are never removed.
  - Inside check 2 the order is the one spec §2.4 lists: `WORKER_ID_REQUIRED`, `ID_TOO_LONG`, `INVALID_ATTEMPT_NUMBER`, `INVALID_RESULT`.
  - `result` is compared exactly: `"SUCCESS"` and a missing or `null` result are `INVALID_RESULT`; a non-string is `MALFORMED_REQUEST` (D-030).
  - `workerId` is compared exactly with the claiming worker, as `requestId` is (D-052).
  - An `attemptNumber` newer than the current attempt is `ATTEMPT_MISMATCH`, like an older one (spec §2.4 "matches the current attempt").

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-60 | 2 | `domain/RunCompleteTest` |
| T-61 | 2 | `domain/RunCompleteTest` |
| T-62 | 2 | `domain/RunCompleteTest` |
| T-63 | 2 | `domain/RunCompleteTest` |
| T-64 | 2 (U), 4 (A) | `domain/RunCompleteTest`, `api/CompleteApiTest` |
| T-65 | 2 (U), 4 (A) | `domain/RunCompleteTest`, `api/CompleteApiTest` |
| T-66 | 2 (U), 4 (A) | `domain/RunCompleteTest`, `api/CompleteApiTest` |
| T-67 | 4 (unit support in 2) | `api/CompleteApiTest` (`domain/CompletionResultTest` supporting) |
| T-68 | 4 | `api/CompleteApiTest` |
| T-69 | 4 (unit support in 2) | `api/CompleteApiTest` (`domain/RunCompleteTest` supporting) |
| T-70 | 4 (service support in 3) | `api/CompleteApiTest` (`application/RunServiceCompleteTest` supporting) |
| T-71 | 4 | `api/CompleteApiTest` |
| T-72 | 3 | `application/ConcurrentCompleteTest` |
| T-73 | 4 | `api/CompleteApiTest` |
| T-74 | 2 | `domain/RunCompleteTest` |
| T-75 | 2 | `domain/RunCompleteTest` |
