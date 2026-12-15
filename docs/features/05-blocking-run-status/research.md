---
slice: 05-blocking-run-status
phase: research
git_commit: 5139606
date: 2026-12-15
status: draft
---

# Research: Blocking propagation and run status

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
Slice 04 built `Run.complete` with T2, T3 and T4, the reverse dependency map `dependentsByStepId`, and left a marked hole for T5 in the final-failure branch. `Run.status()` is hard-coded to `RUNNING`, so every summary, start response and completion response says `running`. This slice adds the T5 cascade (transitive, in the same operation, eagerly stored), derives run status from step statuses (R-7, D-004), adds I-5 and I-8 to the test oracle, and logs one `step_transition` line per blocked step. No new endpoints. The main risk is the known trap from slice 04 (issue #13): `StepState.dependencySucceeded()` only accepts `pending`, so a late success into a `blocked` diamond dependent would throw after the success is applied (half-applied change, 500). A second open point is what `workerId` and `attemptNumber` a `pending → blocked` log line carries; NFR-14 requires both and the current `TransitionLog` would throw on a `null` worker.

## Relevant rules
- assessment, Rules: "if any dependency becomes failed or blocked, dependent steps should become blocked"; "blocked status should propagate transitively"; summary `runStatus` is one of running, succeeded, failed.
- spec R-2: a dependency `failed` or `blocked` → dependent `blocked`, transitively.
- spec R-7 (D-004): `succeeded` when every step succeeded; `failed` when no step is `pending` or `in_progress` and at least one is `failed` or `blocked`; otherwise `running`.
- spec §2.4: final `fail` → step `failed`, all direct and transitive dependents `blocked` at once (D-016). Response carries `runStatus` (D-023).
- spec §2.2 / T-89: a repeated start returns the existing run with its current (final) status.
- spec NFR-14: one log line per state change with `runId`, `stepId`, `workerId`, `attemptNumber`, old and new status, in apply order (D-061).
- state-machine T4: effect "run T5 for all dependents". T5: `pending → blocked`, repeat for its dependents, ready set unchanged because a blocked step was never in it.
- state-machine §3: run status derived on every read, never stored. Because T5 is eager, rule 2 means "nothing can progress".
- state-machine §4: I-5 (a failed/blocked dependency ⇒ step `blocked`), I-6 (`blocked` ⇒ `attemptCount == 0`), I-8 (run status matches §3), I-10 (ready set ⇔ pending and unmet 0), I-11 (`unmetDependencies` = distinct dependencies not `succeeded`, for every step including blocked ones).
- state-machine §5: a failure plus its blocking cascade is all-or-nothing and never seen half-done.
- design §5 (Complete, step 3): on T4, breadth-first walk of the reverse dependency map; every `pending` dependent becomes `blocked`; each step visited once.
- design §5 (Readiness): T4 and T5 leave the ready set alone; "asserted, not handled". A finished run's ready set is always empty, so a claim returns `[]` with no special case.
- D-004: run status derivation (above).
- D-007: claim on a finished run → `200 []`.
- D-016: blocking applied immediately and transitively, stored not computed on read.
- D-054: readiness tracked incrementally; T5 leaves the ready set alone (asserted); I-10/I-11 and the oracle guard it.
- D-060: `version` goes up once per changing call (T5 is part of the same `complete` call, so no extra bump).
- D-061: transition lines are logged by `changeRun` under the run lock, after the save.

## What already exists in the code
- `src/main/java/com/kjhaveri/scheduler/domain/Run.java:28`: `dependentsByStepId`, unmodifiable, built in the constructor (`:37-50`); every step has an entry (possibly empty). T5 walks this. Reused.
- `Run.java:94-130`: `complete`. All checks first (`:95-111`), then T2 (`:113-120`, calls `dependencySucceeded()` on every dependent), T3 (`:121-123`), T4 (`:124-127`) with the comment `// T5 (block dependents) goes here in slice 05.` at `:126`. `version++` once at `:128`. Returns `CompletionOutcome(stepId, status, attemptCount, status())` at `:129`. T5 goes at `:126`.
- `Run.java:117`: T2 loop calls `dependent.dependencySucceeded()` for every dependent with no status check. Once T5 exists this hits blocked dependents (see risks).
- `Run.java:133-135`: `hasRunnableSteps()` = ready set non-empty. Unchanged; T-87/T-90 rely on it.
- `Run.java:154-157`: `status()` returns `RunStatus.RUNNING` always, with a comment naming slice 05. Must be derived. Used by `summary()` (`:163`), `complete` (`:129`), and `RunService.startRun` (`application/RunService.java:47`).
- `Run.java:166-174`: package-private test hooks `readyStepIds()`, `unmetDependencies(stepId)`. Reused by the oracle.
- `src/main/java/com/kjhaveri/scheduler/domain/StepState.java:93-100`: `dependencySucceeded()` guards `PENDING` and `unmetDependencies > 0`. Needs widening to `BLOCKED` (issue #13).
- `StepState.java:102-108`: `requireStatus` helper; a new `block()` uses it (`pending` only).
- `StepState.java:12`: no `block()` yet; status, `attemptCount`, `lastWorkerId` (null until claimed).
- `src/main/java/com/kjhaveri/scheduler/domain/StepStatus.java:9`: `BLOCKED` already exists. `RunStatus.java`: `RUNNING`, `SUCCEEDED`, `FAILED` already exist. `api/StatusNames` maps them (test `StatusNamesTest:18`).
- `src/main/java/com/kjhaveri/scheduler/domain/CompletionOutcome.java:4`: `(stepId, stepStatus, attemptCount, runStatus)`. Carries no blocked step ids, so the service cannot yet log T5 lines.
- `src/main/java/com/kjhaveri/scheduler/application/RunService.java:78-89`: `complete` logs exactly one line (`IN_PROGRESS → outcome.stepStatus()`). T5 lines must be added in the same `changeRun` log function (`:100-109`).
- `RunService.java:40-49`: `startRun` reads `Run::status` under the lock, so T-89 works once `status()` is derived. No change expected.
- `src/main/java/com/kjhaveri/scheduler/application/TransitionLog.java:17-26`: `stepTransition(runId, stepId, workerId, int attemptNumber, from, to)`; `escape(workerId)` at `:22` throws `NullPointerException` on `null`.
- `src/test/java/com/kjhaveri/scheduler/domain/ReadinessOracle.java:34-66`: `assertInvariants` checks I-1 to I-4, I-6, I-7, I-10, I-11; comment at `:34` says I-5 joins in slice 05. I-8 is not checked. Used by 16 call sites, so adding I-5 and I-8 here covers every existing domain test.
- `src/test/java/com/kjhaveri/scheduler/domain/RunCompleteTest.java:58-78`: T-62 pins the gap: dependent `b` stays `PENDING` with `unmetDependencies` 1, outcome `RunStatus.RUNNING`. Must change to `BLOCKED` and `FAILED`.
- `RunCompleteTest.java:80-91`: T-63, single-step workflow failing for good, asserts `RunStatus.RUNNING`; becomes `FAILED`.
- `RunCompleteTest.java:20-32` (T-60) and `application/RunServiceCompleteTest.java:105-117`: assert `RUNNING` where other steps remain pending, so they stay correct. `api/CompleteApiTest.java:60-72` (T-71 final fail): step `a` is still `in_progress`, so `running` stays correct.
- `src/test/java/com/kjhaveri/scheduler/domain/TestWorkflows.java`: `step`, `stepWithAttempts`, `workflow` helpers. Reused.
- `src/test/java/com/kjhaveri/scheduler/application/RunServiceLogTest.java` (T-76) and `RecordingRunRepository`: pattern for log assertions. Reused for T5 log lines.
- `src/test/java/com/kjhaveri/scheduler/api/ClaimApiTest.java`, `RunApiTest.java`: MockMvc patterns for T-84, T-85, T-87, T-89 (A rows).

## What this slice must add
- `StepState.block()`: T5, `pending → blocked`, guarded (`IllegalStateException` otherwise). Leaves `attemptCount` (0) and `lastWorkerId` (null) alone.
- `StepState.dependencySucceeded()`: accept `blocked` as well as `pending` (keeps I-11), never re-adding a blocked step to the ready set (issue #13).
- `Run.complete` T4 branch: breadth-first, transitive walk of `dependentsByStepId`; each `pending` dependent → `block()`; a step already `blocked` is not visited again. All inside the same call, before `version++`.
- An assertion (not handling) that no blocked step is in the ready set (D-054, T-90).
- `Run.status()` derived from step statuses per R-7 / state-machine §3.
- A way for `RunService.complete` to log one `pending → blocked` line per blocked step in the same `changeRun` (e.g. blocked step ids on `CompletionOutcome` or a domain-side list); exact shape is a plan decision.
- `ReadinessOracle.assertInvariants`: add I-5 and I-8.
- Update T-62 and T-63 expectations; add tests for T-80 to T-90.

## Test-plan rows in scope
- T-80 (U): step fails for good → direct `pending` dependents `blocked`.
- T-81 (U): chain a→b→c→d, a fails → b, c, d `blocked` in one operation (D-016).
- T-82 (U): diamond, b fails, c still running → d `blocked`; c continues normally. Per the slice 04 handoff, extend it so c succeeds late (issue #13).
- T-83 (U): two independent branches, one fails → other branch still claimable; run stays `running`.
- T-84 (U+A): all steps succeed → run `succeeded`.
- T-85 (U+A): failure and nothing left pending or in progress → run `failed`.
- T-86 (U): a step failed but another is `in_progress` → run `running`.
- T-87 (A): claim on a `succeeded` run and on a `failed` run → `200 []` (D-007).
- T-88 (U): blocked steps → `attemptCount` 0, never claimable, never change.
- T-89 (A): idempotent start repeated after the run finished → 200, existing run with its final status.
- T-90 (U): a step fails for good with `pending` dependents; a run whose steps are all terminal → no blocked step ever in the ready set; finished run's ready set empty (D-054).

## Risks and open questions
- **CONFLICT (minor, doc vs doc, resolved):** the slice 04 handoff ("Next slice must know") says T5 should "set each `pending` dependent to `blocked`, and remove it from the ready set (D-054)". D-054 (Active), state-machine T5 and design §5 say T5 leaves the ready set alone because a blocked step was never in it, "asserted, not handled". **Resolved by the human (2026-12-15): D-054 wins.** T5 does not touch the ready set; the plan asserts that no blocked step is in it (T-90). No new decision entry needed, since D-054 already says this.
- **Open question: T5 log line fields.** NFR-14 and design §7 require `workerId` and `attemptNumber` on every `step_transition` line. A blocked step has `lastWorkerId == null` and `attemptCount == 0`, and `TransitionLog.escape(null)` throws (`TransitionLog.java:22`). The docs do not say whether the line carries the completing worker and attempt (the cause), the blocked step's own `null`/0, or something else. Likely needs a decision entry (Affects: spec NFR-14, design §7, test-plan).
- **Known trap (issue #13):** `StepState.dependencySucceeded()` (`StepState.java:93-100`) requires `pending`. Diamond `d ← b, c`: c fails for good (d blocked), then b succeeds → `IllegalStateException` in the T2 loop (`Run.java:115-120`) after `state.succeed()` has already run, so a half-applied change (violates state-machine §5) and a 500. Fix by accepting `blocked` (still lowering the count, keeping I-11) and never adding a blocked step to the ready set. Must be fixed in this slice, with T-82 extended.
- **I-11 for blocked steps:** I-11 counts dependencies not `succeeded` for every step, and the oracle checks it for blocked steps too. So a blocked step's counter must keep dropping on later successes (the fix above), not be frozen or zeroed.
- **Diamond double-blocking:** if b and c both fail for good, d is reached twice. The walk must skip a step already `blocked`, and the second failure must not log a second `pending → blocked` line for d.
- **Run status cost:** deriving on every read is O(V) per summary, start and completion response. Acceptable for NFR-9 sizes; counting per status inside `Run` is an alternative. Plan decision; either way it is derived, never stored (D-004).
- **Existing tests that change:** T-62 (`RunCompleteTest.java:58-78`) and T-63 (`:80-91`) assert `pending`/`RUNNING` and will fail once T5 and R-7 exist. Expected; the handoff says to update them.
- **STATUS.md is stale (not a behaviour conflict):** it says slice 04 is "PR open, tag on merge", but `main` has the merge (`5139606`) and tag `slice-04` exists. `/close-slice` for 05 rewrites STATUS anyway.
