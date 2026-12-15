---
slice: 04-complete
phase: research
git_commit: 2bccb34
date: 2026-12-15
status: draft
---

# Research: 04-complete (complete step attempt and retries)

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
Slices 00 to 03 built a run that can be started, read and claimed: `Run` keeps a ready set sorted by `ClaimOrder` and an `unmetDependencies` counter per step, but nothing ever lowers that counter or puts a step back in the set. A claimed step stays `in_progress` forever. This slice adds `Run.complete` with the D-017 check order and transitions T2 (success), T3 (fail with retries left) and T4 (fail on the last attempt). It also adds the reverse dependency map, the `POST /runs/{runId}/steps/{stepId}/completions` endpoint, five new error codes and the transition log lines. Blocking (T5) and the derived run status stay out of scope (slice 05). So after this slice, a final failure leaves its dependents `pending` and every response still says `runStatus: running`. The main risks are keeping the ready set and the counters in step with the statuses (I-10, I-11), and deciding the log-order open issue carried over from slice 03.

## Relevant rules
- assessment "Complete Step Attempt": only a currently claimed step can be completed; fail with attempts left → runnable again later; fail with none left → `failed`. Invalid: not `in_progress`, wrong `workerId`, wrong `attemptNumber`, invalid result value.
- spec §2.4: request `{workerId, attemptNumber, result}`; checks in D-017 order; effects; response `{runId, stepId, stepStatus, attemptCount, runStatus}` with 200.
- spec §4.2: `STEP_NOT_FOUND` 404, `INVALID_ATTEMPT_NUMBER` 400 (missing or < 1), `INVALID_RESULT` 400 (not `success` or `fail`), `STEP_NOT_IN_PROGRESS` 409, `WORKER_MISMATCH` 409, `ATTEMPT_MISMATCH` 409. `MALFORMED_REQUEST` for wrong JSON types; values are never converted (D-030).
- spec R-1: runnable = `pending` and all dependencies `succeeded`. R-4: `maxAttempts` includes the first attempt.
- spec NFR-1: complete is atomic per run, no lost updates. NFR-4: proven by multi-threaded tests (T-72).
- spec NFR-14: one `step_transition` line per state change, control characters escaped (D-045).
- state-machine T2: `in_progress` → `succeeded`; each dependent's `unmetDependencies -= 1`, a dependent at 0 joins the ready set.
- state-machine T3: `in_progress` → `pending` when `attemptCount < maxAttempts`; rejoins the ready set at once.
- state-machine T4: `in_progress` → `failed` when `attemptCount == maxAttempts`; "run T5 for all dependents" (T5 deferred, see risks).
- state-machine §4: I-1 to I-3, I-6, I-7, I-10, I-11 must hold after every operation (I-4 and I-5 need T5 to hold after a final failure).
- state-machine §5: the domain method applies everything or throws before changing anything.
- design §2: `StepState` has one method per transition with a status guard; `Run` precomputes a reverse dependency map at creation.
- design §4: complete goes through the single change method (`changeRun`), which saves (D-051).
- design §5 "Readiness" and "Complete": T2 lowers dependents' counts; T3 puts the step back; T4/T5 leave the set alone (asserted, not handled).
- D-010: a failed attempt with retries left is claimable immediately, ordered by the normal rules.
- D-017: run exists → input valid → step exists → `in_progress` → worker matches → attempt matches. First failure wins.
- D-019: repeating a completion that was already applied → `409 STEP_NOT_IN_PROGRESS`.
- D-023: completion response body.
- D-038: unknown fields ignored on this endpoint; the URL's `runId`/`stepId` win over any in the body.
- D-045: `workerId` over 128 characters → `400 ID_TOO_LONG`; escape control characters in log lines.
- D-054: readiness tracked as it changes (counters + ready set).
- D-051: only `changeRun` changes a run. D-060: `version++` once per call, only if something changed.
- D-059 (claim) is the model for doing the cheap checks before the lock.

## What already exists in the code
- `src/main/java/com/kjhaveri/scheduler/domain/Run.java:15`: the aggregate. Reused and extended.
  - `:22` `stepStates` (`TreeMap` by stepId), `:24` `readySet` (`TreeSet<StepDefinition>` by `ClaimOrder`), `:26` `version`.
  - `:29-41` constructor sets `unmetDependencies` and fills the ready set. No reverse dependency map yet; it goes here.
  - `:44` static `checkMaxCount`: the pattern for a static input check the service can call before the lock.
  - `:56-70` `claim`: checks input first, then changes, then `version++` only if something changed. The model for `complete`.
  - `:95-97` `status()` always returns `RUNNING` (slice 05 replaces it).
  - `:107`, `:112` package-private test hooks `readyStepIds()` and `unmetDependencies(stepId)`.
  - The ready set holds `StepDefinition`, so T2/T3 need the step's definition, found via `definition.steps()` (no step-id → definition map yet).
- `src/main/java/com/kjhaveri/scheduler/domain/StepState.java:4`: package-private mutable state. `:39-47` `claim` (T1) with an `IllegalStateException` guard. T2/T3/T4 and a `dependencySucceeded()`-style counter decrement must be added here with the same kind of guard.
- `src/main/java/com/kjhaveri/scheduler/domain/StepStatus.java:4`: all five statuses already exist.
- `src/main/java/com/kjhaveri/scheduler/domain/ErrorCode.java:9-18`: has `RUN_NOT_FOUND`, `WORKER_ID_REQUIRED`, `ID_TOO_LONG`. Needs `INVALID_ATTEMPT_NUMBER`, `INVALID_RESULT`, `STEP_NOT_FOUND`, `STEP_NOT_IN_PROGRESS`, `WORKER_MISMATCH`, `ATTEMPT_MISMATCH`.
- `src/main/java/com/kjhaveri/scheduler/domain/IdRules.java:23` `checkWorkerId`: reused as-is for check 2.
- `src/main/java/com/kjhaveri/scheduler/application/RunService.java`:
  - `:59-73` `claim`: run-exists check via `repository.findLock(runId).isEmpty()` (`:60`), input checks, then `changeRun`, then log lines after the lock. `complete` follows the same shape.
  - `:80-86` `changeRun`: the only saving path (D-051). An exception from the change skips the save.
  - `:89-97` `withRunLock` (read only); `:99` `runNotFound()`.
- `src/main/java/com/kjhaveri/scheduler/application/TransitionLog.java:17` `stepTransition(runId, stepId, workerId, attemptNumber, from, to)`: reused for T2 to T4 lines. The claim logs `PENDING → IN_PROGRESS` hard-coded at `RunService.java:69-70`; complete needs the new status from the domain result.
- `src/main/java/com/kjhaveri/scheduler/api/RunController.java:16-47`: add the completion handler here. `:36-41` `claim` is the pattern.
- `src/main/java/com/kjhaveri/scheduler/api/ClaimRequest.java:10-11`: `@JsonIgnoreProperties(ignoreUnknown = true)` record with a boxed `Integer` so a missing value reaches the service. The completion request needs the same (`Integer attemptNumber`, `String result`).
- `src/main/java/com/kjhaveri/scheduler/api/StatusNames.java:14-19`: lower-case JSON names for `stepStatus` and `runStatus`.
- `src/main/java/com/kjhaveri/scheduler/api/GlobalErrorHandler.java:33-47`: the single status table. Every new `ErrorCode` needs an entry; `GlobalErrorHandlerTest` (`@EnumSource(ErrorCode.class)`, line 23) fails otherwise.
- `src/main/resources/application.properties`: `allow-coercion-of-scalars=false`, `accept-float-as-int=false`. So `"attemptNumber": "1"`, `1.0` or `"result": 1` are `MALFORMED_REQUEST`, not the business codes. `result` must be a `String` in the request (not an enum), or `"done"` would become `MALFORMED_REQUEST` instead of `INVALID_RESULT`.
- Tests:
  - `src/test/java/com/kjhaveri/scheduler/domain/ReadinessOracle.java:35-62` `assertInvariants`: checks I-1 to I-3, I-6, I-7, I-10, I-11 against a full scan. Reuse after every step of the new tests. It does not check I-4 or I-5, so it will not trip over the missing T5.
  - `src/test/java/com/kjhaveri/scheduler/domain/TestWorkflows.java`: `step(...)` always uses `MAX_ATTEMPTS = 3`. T-63 (`maxAttempts` 1) needs a variant that takes `maxAttempts`.
  - `RunClaimTest` (domain, includes the two D-060 version tests), `RunServiceClaimTest` (save once), `ClaimApiTest`, `ConcurrentClaimTest` (`CountDownLatch` start gate, T-49): models for the new tests.

## What this slice must add
- `Run`: a reverse dependency map (step → dependents), built in the constructor (design §2).
- `Run.complete(stepId, workerId, attemptNumber, result)`: D-017 checks 3 to 6, then T2/T3/T4, ready-set and counter updates, `version++` once. Every check before the first change.
- Static input checks callable before the lock, like `checkMaxCount`: attempt number (missing or < 1) and result (`success` / `fail`).
- A domain type for the result value (`success` / `fail`), and a return value from `complete` carrying what the response and the log line need (step status before and after, attempt count, run status).
- `StepState`: methods for T2, T3, T4 and for lowering `unmetDependencies`, each with a status guard.
- `ErrorCode`: six new codes (listed above) and their `GlobalErrorHandler` entries.
- `RunService.complete(runId, stepId, workerId, attemptNumber, result)`: run-exists check, input checks, `changeRun`, one `step_transition` log line.
- `api`: `CompleteRequest` (ignores unknown fields), `CompletionResponse` `{runId, stepId, stepStatus, attemptCount, runStatus}`, and `POST /runs/{runId}/steps/{stepId}/completions` in `RunController`.
- `TestWorkflows`: a step builder with a chosen `maxAttempts`.

## Test-plan rows in scope
- T-60 (U): `success` → step `succeeded`; its dependents become runnable.
- T-61 (U): `fail` with attempts left, then claim by another worker → `pending`; next claim gives attempt 2 and updates `lastWorkerId` (D-010, D-012).
- T-62 (U): `fail` on the last attempt → `failed`.
- T-63 (U): `maxAttempts` 1 and `fail` → `failed` at once.
- T-64 (U+A): complete a `pending` step, a `succeeded` step, and the same completion twice → 409 `STEP_NOT_IN_PROGRESS` (D-019).
- T-65 (U+A): wrong `workerId` → 409 `WORKER_MISMATCH`.
- T-66 (U+A): old `attemptNumber` after a retry was claimed (fencing) → 409 `ATTEMPT_MISMATCH`.
- T-67 (A): `result` = `"done"` → 400 `INVALID_RESULT`.
- T-68 (A): `attemptNumber` missing; 0 → 400 `INVALID_ATTEMPT_NUMBER`.
- T-69 (A): unknown `stepId` → 404 `STEP_NOT_FOUND`.
- T-70 (A): check order pairs → first failing check wins (D-017).
- T-71 (A): response body `{runId, stepId, stepStatus, attemptCount, runStatus}` (D-023).
- T-72 (C): threads claiming and completing on one run at once → I-1 to I-7 hold, no lost updates.
- T-73 (A): the exercise's completion body with `runId` and `stepId` in it → 200, same result (D-038); `workerId` of 129 characters → 400 `ID_TOO_LONG` (D-045).
- T-74 (U): d depends on b and c; after b, d not runnable (`unmetDependencies` 1); after c, runnable (D-054).
- T-75 (U): `fail` with retries left on a priority-9 step while a priority-5 step is runnable → back in the ready set and claimed first.
- Also, per the slice 03 handoff: version tests for `complete` (D-060) and a "saves once" test like `RunServiceClaimTest` (D-051).

## Risks and open questions
No **CONFLICT** found between the docs, or between the docs and the code.

- **Final failure without T5.** slices.md defers blocking to slice 05, but state-machine T4, spec §2.4 and D-016 say dependents are blocked in the same operation. Until slice 05, a `failed` step's dependents stay `pending` with `unmetDependencies > 0`, so I-5 does not hold and the run never finishes. This is a planned gap, not a conflict. T-72 and any test that asserts I-4/I-5 must avoid final failures with dependents, or the plan should say which invariants are checked. The plan should leave an obvious place in `Run.complete` for T5.
- **`runStatus` in the response is always `running`** (`Run.java:95-97`), even when every step has succeeded. T-71 should assert the field's presence and current value, and slice 05 will change it. Say so in the handoff.
- **Log order (open issue from slice 03, GitHub issue labelled `deferred`).** Lines are logged after the lock is released, so a T3 completion and an immediate re-claim by another thread can log in reverse order. This slice must either log under the lock, or keep logging outside it and document the order in design §7. Either choice needs a decision entry. Logging under the lock goes against the comment at `RunService.java:67`.
- **Where the input checks run.** D-017 fixes their order, but nothing says whether checks 1 and 2 run before the lock. The slice 03 handoff says to follow the claim's pattern (before the lock), and the result is the same either way, since runs are never removed. Plan should state it.
- **Order within check 2.** Spec §2.4 lists `WORKER_ID_REQUIRED`, `ID_TOO_LONG`, `INVALID_ATTEMPT_NUMBER`, `INVALID_RESULT`, but D-017 just says "input valid". T-70 does not test that order. Use the spec's listed order and test one pair.
- **`result` is case-sensitive.** `"SUCCESS"` is not `success`, so it gives `INVALID_RESULT`. A non-string `result` (number, boolean) gives `MALFORMED_REQUEST` (D-030). A `null` or missing `result` should be `INVALID_RESULT`. None of these are tested by name. Plan should pick and test them.
- **`stepId` in the URL is not validated** (no blank or length check). An unknown or overlong one is `404 STEP_NOT_FOUND` after the input checks. A blank path segment does not reach the endpoint. No doc requires more.
- **`attemptNumber` above the current attempt** on an `in_progress` step is `ATTEMPT_MISMATCH`, same as an older one. Spec covers it ("matches the current attempt"); only the older case is in T-66.
- **T-72 design.** Workers must claim, then complete what they claimed, under a start gate, with enough failures to exercise T3. Use `maxAttempts` high enough (or only `success` on steps with dependents) so final failures don't leave stuck `pending` steps (see T5 above), or the test can't finish by draining the run. Run it 3 times.
- **Finding a `StepDefinition` by id.** T2/T3 add `StepDefinition`s to the ready set. Either keep a map from stepId to definition in `Run`, or keep the definition in `StepState`. A plan choice, no doc fixes it.
