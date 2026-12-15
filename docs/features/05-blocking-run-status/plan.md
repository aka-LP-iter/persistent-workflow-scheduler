---
slice: 05-blocking-run-status
phase: plan
based_on: docs/features/05-blocking-run-status/research.md
git_commit: 7541d78
date: 2026-12-15
status: draft
---

# Plan: Blocking propagation and run status

## Overview
A step that fails for good now blocks every `pending` step that depends on it, directly or transitively, in the same `complete` call (T5, R-2, D-016). Run status is derived from step statuses on every read (R-7, D-004), so summaries, start responses and completion responses finally say `succeeded` or `failed`. Every blocked step gets its own `step_transition` log line (NFR-14). No new endpoints.

## Current state
- `domain/Run.java:94-130` `complete`: all checks first, then T2 (`:113-120`), T3 (`:121-123`), T4 (`:124-127`) with the marker `// T5 (block dependents) goes here in slice 05.` at `:126`. `version++` once at `:128`.
- `Run.java:28` `dependentsByStepId`: reverse dependency map, an entry for every step, in definition order. T5 walks it.
- `Run.java:117`: T2 calls `dependencySucceeded()` on every dependent, whatever its status.
- `Run.java:154-157` `status()`: always `RUNNING`. Read by `summary()`, `complete` and `RunService.startRun` (`application/RunService.java:47`).
- `domain/StepState.java:93-100` `dependencySucceeded()`: requires `PENDING` (issue #13, the trap). No `block()` yet.
- `domain/CompletionOutcome.java`: `(stepId, stepStatus, attemptCount, runStatus)`; carries no blocked steps, so the service cannot log T5.
- `application/RunService.java:78-89` `complete`: logs one line (`in_progress → outcome.stepStatus()`) through `changeRun` (`:100-109`).
- `application/TransitionLog.java:17-26`: `escape(workerId)` throws on `null`.
- Tests: `ReadinessOracle.assertInvariants` checks I-1 to I-4, I-6, I-7, I-10, I-11 (no I-5, no I-8). `RunCompleteTest` T-62 (`:58-78`) pins dependent `pending` and `RUNNING`; T-63 (`:80-91`) pins `RUNNING`.

## What we're NOT doing
- New endpoints (slices.md "Not doing"). No change to request or response bodies: the completion response stays `{runId, stepId, stepStatus, attemptCount, runStatus}` (D-023); blocked step ids are not exposed.
- Claim from any run, `runsWithRunnableSteps`, `tryClaim`, `DispatchService` (slice 05b).
- Golden scenarios, randomized invariant tests, stress tests, metrics such as `scheduler.steps.blocked` (slice 06).
- Storing run status, or keeping per-status counters in `Run`. Status is derived on read by a scan (see Approach).
- Any special case for a claim on a finished run: its ready set is empty (D-007, D-054).
- Updating STATUS.md (stale slice 04 row). `/close-slice` rewrites it.

## Approach
All behaviour lives in the `Run` aggregate (design §2, §5 "Complete"); the service only adds log lines.
- `StepState.block()`: T5, `pending → blocked`, guarded by `requireStatus(PENDING)`. Leaves `attemptCount` (0) and `lastWorkerId` (`null`) alone (I-6).
- `StepState.dependencySucceeded()`: accepts `pending` **or** `blocked` and lowers the count in both (I-11 counts for every step). `Run`'s T2 loop adds a dependent to the ready set only if it is `pending` and its count reached 0. This removes the issue #13 half-apply: no exception can be thrown after `state.succeed()`.
- `Run.complete`, T4 branch: a private `blockDependents(stepId)` does a breadth-first walk of `dependentsByStepId` from the failed step with an `ArrayDeque`. A dependent that is `pending` is blocked and queued; one already `blocked` is skipped (it and its dependents were blocked earlier). Any other status is impossible (state-machine §2: an `in_progress` or finished step's dependencies all succeeded), so `block()`'s guard throws. Before blocking, `Run` checks the step is not in the ready set and throws `IllegalStateException` if it is: "asserted, not handled" (D-054). Returns the blocked step ids in walk order. Still one `version++` per call (D-060).
- `Run.status()`: one pass over `stepStates` per R-7 / state-machine §3: all `succeeded` → `SUCCEEDED`; else none `pending` or `in_progress` → `FAILED`; else `RUNNING`. O(V) per read, fine at NFR-9 sizes and nothing to keep in step (compare D-054's trade-off). Derived, never stored (D-004).
- `CompletionOutcome` gains `List<String> blockedStepIds` (unmodifiable, walk order, empty unless T4 blocked something). Domain-only data for the service's log lines; `CompletionResponse.from` ignores it.
- `RunService.complete`: the log function returns the step's own line, then one `pending → blocked` line per `blockedStepIds` entry, all inside the same `changeRun` (D-061). Field values for those lines need decision D-062 (below); `TransitionLog` changes only as that decision says.

## Phase 1: Run status derived from step statuses (R-7, I-8)
**Changes**
- `domain/Run.java`: `status()` derived as above; remove the slice 05 comment.
- `test/.../domain/ReadinessOracle.java`: add I-8: `run.status()` (and `run.summary().runStatus()`) equals a status the oracle computes independently from the summary's step statuses. Update the class comment.
- `test/.../domain/RunCompleteTest.java`: T-63 (single step, `maxAttempts` 1, `fail`) now expects `RunStatus.FAILED`. T-62 keeps `pending` / `RUNNING` in this phase (dependent `b` is still pending until phase 2, and R-7 says `running`).

**Tests first**
- New `domain/RunStatusTest`:
  - T-84 (U): a→b; claim and succeed both → `SUCCEEDED`, also in `summary()` and the last `CompletionOutcome`. Plus a single-step run.
  - T-85 (U, part 1): single step fails for good → `FAILED`. (The blocked half is in phase 2.)
  - T-86 (U): independent `a` and `b`; `a` fails for good while `b` is `in_progress` → `RUNNING`; then `b` succeeds → `FAILED`.
  - A fresh run → `RUNNING`.
  - Each test calls `ReadinessOracle.assertInvariants` (I-8) after every operation.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] No step state is ever stored as run status; `status()` has no field behind it.

## Phase 2: T5 blocking cascade and the late-success fix (R-2, D-016, D-054, issue #13)
**Changes**
- `domain/StepState.java`: add `block()`; widen `dependencySucceeded()` to `pending` or `blocked` (still throws at count 0); update javadoc (the I-4 remark no longer covers every case).
- `domain/Run.java`: T2 loop adds to the ready set only a `pending` dependent at count 0; T4 branch calls `blockDependents(stepId)` with the ready-set assertion; the result goes into `CompletionOutcome`.
- `domain/CompletionOutcome.java`: add `List<String> blockedStepIds` (compact constructor `List.copyOf`). Update the 5 existing constructor calls in `RunCompleteTest` and `RunServiceCompleteTest` (`List.of()`, or the blocked ids).
- `test/.../domain/ReadinessOracle.java`: add I-5 (any dependency `failed` or `blocked` ⇒ step `blocked`).
- `test/.../domain/RunCompleteTest.java`: T-62 now expects `b` `BLOCKED`, `unmetDependencies` still 1, outcome `FAILED` with `blockedStepIds` `[b]`.

**Tests first**
- `domain/StepStateTest`: `block()` from `pending` works and keeps `attemptCount` 0 and worker `null`; from `in_progress`, `succeeded`, `failed`, `blocked` throws. `dependencySucceeded()` on a `blocked` step lowers the count; on `in_progress` throws; at count 0 throws.
- New `domain/RunBlockingTest`:
  - T-80: b and c both depend on a; a fails for good → b and c `blocked`, `blockedStepIds` `[b, c]` in definition order.
  - T-81: chain a→b→c→d; a fails for good → b, c, d `blocked` in that one call, `blockedStepIds` `[b, c, d]`; `version` went up by exactly 1 (D-060).
  - T-82: diamond d ← b, c (both ← a). b fails for good while c is `in_progress` → d `blocked`; c then succeeds normally (no exception, c `succeeded`, d still `blocked`, `unmetDependencies(d)` drops from 2 to 1, I-11); run `FAILED`. Mirror case: c fails for good first, then b succeeds late (issue #13).
  - T-83: two branches a→b and x→y; a fails for good → b `blocked`, x still claimable, then y; run `RUNNING` until y finishes.
  - T-85 (U, part 2): a→b, a fails for good, nothing else left → b `blocked`, run `FAILED`.
  - T-88: blocked steps have `attemptCount` 0 and `lastWorkerId` `null`; repeated claims never return them; a second final failure in a diamond (b and c both fail) leaves d `blocked`, unchanged, and `blockedStepIds` empty for the second failure; completing a blocked step → 409 `STEP_NOT_IN_PROGRESS`.
  - T-90: after a final failure with `pending` dependents, `readyStepIds()` contains no blocked step; a run whose steps are all terminal (succeeded, failed, blocked mix; and an all-succeeded run) has an empty ready set and `hasRunnableSteps()` false.
  - Every test calls `ReadinessOracle.assertInvariants` (now I-5, I-8, I-10, I-11) after every operation.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] The `// T5 ... slice 05` comment is gone; T5 is the only place that calls `block()`.
- [ ] A late success into a blocked diamond dependent neither throws nor half-applies.

## Phase 3: Log lines for blocked steps (NFR-14, D-061, D-062)
Starts only after the human approves D-062. This phase adds the D-062 entry to `docs/decisions.md` and updates every doc it lists under **Affects** in the same commit, as slice 04 did with D-061.

**Changes**
- `application/RunService.java`: `complete`'s log function emits the step's line, then one `TransitionLog.stepTransition(runId, blockedId, <D-062 workerId>, <D-062 attemptNumber>, PENDING, BLOCKED)` per `blockedStepIds` entry, in walk order.
- `application/TransitionLog.java`: only if D-062 needs it (with the recommended option: a `null` workerId is written as an empty value, `workerId=`).
- Docs per D-062 **Affects**.

**Tests first**
- `application/TransitionLogTest`: the blocked-step line format (per D-062).
- `application/RunServiceLogTest`:
  - T-81 (log): chain a→b→c, `a` fails for good → lines `a in_progress→failed`, then `b pending→blocked`, `c pending→blocked`, in that order, all written under the run lock.
  - T-88 (log): diamond, second final failure → only its own `in_progress→failed` line, no second line for d.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Every state change, T5 included, has exactly one line; none for a rejected completion (T-76 still green).

## Phase 4: API checks for finished runs
No production code expected; if a test fails, stop and report.

**Tests first**
- `api/RunApiTest`:
  - T-84 (A): run a two-step workflow to success through the API → `GET /runs/{runId}` `runStatus` `succeeded`; the last completion response says `succeeded`.
  - T-85 (A): a→b, `a` fails for good → completion response `runStatus` `failed`; summary shows `a` `failed`, `b` `blocked` with `attemptCount` 0 and `lastWorkerId` `null`, `runStatus` `failed`.
  - T-89: repeat `POST /workflows/{name}/runs` with the same `requestId` after the run succeeded, and after one failed → 200, same `runId`, final `runStatus`.
- `api/ClaimApiTest`:
  - T-87: `POST /runs/{runId}/claims` on a `succeeded` run and on a `failed` run → 200 `[]`.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `CompleteApiTest` T-71 still says `running` (step `a` still in progress there).

## Decisions needed or made
- **D-062 (proposed): fields of a `pending → blocked` log line.** NFR-14 requires `workerId` and `attemptNumber` on every line, but a blocked step was never claimed (`lastWorkerId` `null`, `attemptCount` 0), and `TransitionLog.escape(null)` throws.
  - **Recommended (A):** the line describes the blocked step itself, like every other line does: `attemptNumber=0` (its `attemptCount`, I-6) and an empty `workerId=` (its `lastWorkerId` is `null`). Empty is unambiguous because a real `workerId` can never be blank. The cause is the `in_progress → failed` line written just before, under the same lock (D-061). Trade-off: a reader must look one line up for the cause. In production: the audit table (design §8.3) can carry a `caused_by_step_id` column.
  - Alternative (B): `workerId` of the worker whose final failure caused the block, `attemptNumber=0`. Names an actor, but mixes another step's worker into this step's line, and it does not match the step's summary.
  - Alternative (C): A or B plus a new `causeStepId=` field on T5 lines. Clearest, but adds a field NFR-14 does not ask for.
  - Affects: spec.md NFR-14, design.md §7, test-plan.md (T-81 expected column gains the log lines), tradeoffs.md.
- Plan choices that need no decision entry (they change no behaviour, and D-004 / D-054 already cover them): run status by an O(V) scan rather than counters; blocked step ids carried on `CompletionOutcome`; the ready-set check in T5 throws `IllegalStateException`.

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-80 | 2 | `RunBlockingTest` |
| T-81 | 2, 3 | `RunBlockingTest`; `RunServiceLogTest` (log lines) |
| T-82 | 2 | `RunBlockingTest` (with the late-success case, issue #13) |
| T-83 | 2 | `RunBlockingTest` |
| T-84 | 1, 4 | `RunStatusTest` (U); `RunApiTest` (A) |
| T-85 | 1, 2, 4 | `RunStatusTest`, `RunBlockingTest` (U); `RunApiTest` (A) |
| T-86 | 1 | `RunStatusTest` |
| T-87 | 4 | `ClaimApiTest` |
| T-88 | 2, 3 | `RunBlockingTest`, `StepStateTest`; `RunServiceLogTest` |
| T-89 | 4 | `RunApiTest` |
| T-90 | 2 | `RunBlockingTest` (plus I-10 in `ReadinessOracle` everywhere) |
| T-62, T-63 (changed) | 1, 2 | `RunCompleteTest` |
