---
slice: 05b-claim-any-run
phase: research
git_commit: 0888090
date: 2026-12-15
status: draft
---

# Research: 05b-claim-any-run (claim from any run)

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
The Run platform already has everything a per-run claim needs: the ready set, `Run.hasRunnableSteps()` (O(1)), `Run.claim`, and `RunService.changeRun`, which saves and logs under the run lock. Nothing for a claim from any run exists yet: no `DispatchService`, no `POST /claims`, no way to list runs, and no `tryLock` path into a run. The slice adds `RunService.runsWithRunnableSteps()` and `RunService.tryClaim(runId, workerId, 1)` (both `tryLock`), a `DispatchService` that keeps `lastServed` per run and a turn counter (D-058), a response item that carries `runId`, and the endpoint. The `RunRepository` port needs a new method to list run ids, which no doc names yet. The main risks are keeping one change method (D-051) while adding a `tryLock` variant, making T-94's "drained between listed and claimed" case deterministic. A possible conflict with the assessment's claim-order rule was resolved by the human: the rule is per run (below).

## Relevant rules
- assessment, "Claim Runnable Steps": input is `runId`, `workerId`, `maxCount`; returns up to `maxCount` ready steps, marks them `in_progress`, includes `attemptNumber`. Unchanged by this slice.
- assessment, "Rules": "when multiple runnable steps are available, claim them in this order: higher priority first, lexicographically smaller stepId second". See **CONFLICT (possible)** below.
- spec §1: glossary adds **Ready run** (a run with at least one runnable step, D-058). Use the term in names.
- spec §2.3: per-run claim, unchanged. Check order D-059 (run → workerId blank → workerId too long → maxCount).
- spec §2.8: `POST /claims` with `{workerId, maxCount}`. Up to `maxCount` steps from any runs, ready runs take turns one step per turn, steps from one run in claim order. Each claimed step changes as in §2.3. `[]` when no run has a runnable step. A busy run is skipped, not waited for. A `runId` in the body is ignored (D-038). `200` items are `{runId, stepId, attemptNumber}`. Errors: `400 WORKER_ID_REQUIRED`, `400 ID_TOO_LONG`, `400 INVALID_MAX_COUNT`, same as §2.3. Never `404`.
- spec R-3: claim order within a run is priority desc, then stepId asc.
- spec R-8: ready runs take turns, one step per turn, least recently served first; a never-served run first. Priority orders steps within a run only (D-058).
- spec NFR-2: a claim from any run never waits for a run lock; it skips a busy run.
- spec NFR-9: a claim from any run with 1,000 ready runs under 50 ms p99 (tested in slice 06, T-107).
- spec NFR-14: one log line per state change, in apply order, under the lock (D-061). Applies to steps claimed through dispatch.
- spec NFR-22: when some run has a runnable step and no other claim runs at the same time, a claim from any run returns at least one step.
- spec NFR-23: while a ready run waits, no other run gets two turns, unless the waiting run is busy at that moment.
- state-machine I-10: a step is in the ready set ⇔ `pending` and `unmetDependencies == 0`. Dispatch must not change this; it claims only through `Run.claim`.
- state-machine §5: every run change is under that run's lock, all or nothing. Nothing outside the run is updated when it changes; Dispatch asks Run which runs have work.
- design §1: three platforms. Dispatch → Run → Workflow, never back. Dispatch never touches a step.
- design §3: `DispatchService` keeps `ConcurrentHashMap<String, Long>` `lastServed` and an `AtomicLong` turn counter. Not behind a port.
- design §4: `tryLock` for a claim from any run; one run lock held at a time; `lastServed` updated after a turn, outside any run lock.
- design §5 "Claim from any run": the five-step algorithm (list ready runs with `tryLock` → order by `lastServed`, never served = 0, ties by `runId` → pass with `tryClaim(…, 1)` → repeat passes over runs that gave a step → return in claim order with `runId`).
- D-038: unknown fields ignored on every endpoint except `POST /workflows`.
- D-039: `maxCount` only needs to be ≥ 1, no upper limit.
- D-045: `workerId` over 128 characters is `400 ID_TOO_LONG`, checked right after blank.
- D-051: `withRunLock` does not save; one change method saves; claim and complete must use it.
- D-054: ready set kept as it changes; `hasRunnableSteps()` is "the set is not empty".
- D-056: only `RunService` uses `RunRepository`; `RunService` never depends on `DispatchService`.
- D-058: the dispatch design above; losing `lastServed` costs fairness only; turns ignore run size and priority.
- D-061 (not in the slice's list, but applies): transition log lines written under the run lock, after save.

## What already exists in the code
- `src/main/java/com/kjhaveri/scheduler/application/RunService.java:62-73`: `claim(runId, workerId, maxCount)`. Checks run exists (`findLock`), then `IdRules.checkWorkerId`, then `Run.checkMaxCount`, then `changeRun` with one `pending → in_progress` log line per step. `tryClaim` reuses the log-line mapping; it can't reuse the method as is, because it must skip, not 404 and not block.
- `RunService.java:113-122`: `changeRun(runId, change, logLines)`, the single change method (D-051, D-061). Built on `withRunLock`, which calls `lock.lock()`. `tryClaim` needs the same save-then-log behaviour with `tryLock` instead.
- `RunService.java:125-133`: `withRunLock(runId, operation)`, blocking `lock()`, read only. `runsWithRunnableSteps()` needs a `tryLock` read equivalent.
- `RunService.java:24-38`: constructor is package-private (`WorkflowService`, `RunRepository`, `RunIdGenerator`). Tests in `application` build it directly (e.g. `RunServiceClaimTest.java:30-37`, `ConcurrentClaimTest.java:36-43`). `DispatchService` will take a `RunService` the same way.
- `src/main/java/com/kjhaveri/scheduler/domain/RunRepository.java:8-35`: port with `createIfAbsent`, `findById`, `findLock`, `save`. **No method lists runs.** `runsWithRunnableSteps()` needs one (for example `findAllRunIds()`).
- `src/main/java/com/kjhaveri/scheduler/persistence/InMemoryRunRepository.java:19`: `entriesById` is a `ConcurrentHashMap<String, RunEntry>`; its key set can back a new listing method (weakly consistent iteration, safe with concurrent `createIfAbsent`).
- `src/test/java/com/kjhaveri/scheduler/application/RecordingRunRepository.java:12-39`: second `RunRepository` implementation (test only). Must implement any new port method.
- `src/main/java/com/kjhaveri/scheduler/domain/Run.java:77-91`: `claim(workerId, maxCount)` takes the first `maxCount` of the ready set, applies T1, bumps `version` once if anything was claimed (D-060), checks input first. Reused unchanged with `maxCount` 1.
- `Run.java:145-147`: `hasRunnableSteps()`, O(1). Finished runs return `false` (T-87, T-90), so dispatch needs no "finished run" case.
- `Run.java:58-62`: `Run.checkMaxCount(Integer)` (public static); `src/main/java/com/kjhaveri/scheduler/domain/IdRules.java:23-31`: `checkWorkerId`. Both reused for the `POST /claims` input checks.
- `src/main/java/com/kjhaveri/scheduler/domain/ClaimedStep.java:4`: `record ClaimedStep(String stepId, int attemptNumber)`, no `runId`. Dispatch results need the `runId` too.
- `src/main/java/com/kjhaveri/scheduler/api/RunController.java:35-41`: per-run claim endpoint, the model for the new one. `RunController` takes only `RunService`; the new endpoint needs `DispatchService`, so likely a new controller.
- `src/main/java/com/kjhaveri/scheduler/api/ClaimRequest.java:10-11`: `@JsonIgnoreProperties(ignoreUnknown = true) record ClaimRequest(String workerId, Integer maxCount)`. Same body shape as `POST /claims`, so it can be reused (its Javadoc names the per-run endpoint and would need widening).
- `src/main/java/com/kjhaveri/scheduler/api/ClaimedStepResponse.java:6-10`: `{stepId, attemptNumber}`. The new endpoint needs `{runId, stepId, attemptNumber}`.
- `src/main/java/com/kjhaveri/scheduler/application/TransitionLog.java`: `stepTransition(...)` builds the log line; reused for dispatched claims.
- `src/test/java/com/kjhaveri/scheduler/ArchitectureTest.java:55-76`: T-54 rules. The Dispatch rule (lines 71-76) matches `DispatchService` by simple name because the class did not exist yet. The rule "only `RunService` uses `RunRepository`" (63-69) already stops `DispatchService` from touching the run store.
- Test helpers: `src/test/java/com/kjhaveri/scheduler/domain/TestWorkflows.java` (`step`, `stepWithAttempts`, `workflow`) and `ReadinessOracle.assertInvariants` (I-1 to I-8, I-10, I-11). Both package-private in `domain`, so `application` tests can't use them directly today.
- `api` tests to copy for shape: `ClaimApiTest` (T-46 to T-48, T-51, T-87), `RunApiTest`.

## What this slice must add
- `RunRepository` port: a method that lists all run ids, plus implementations in `InMemoryRunRepository` and `RecordingRunRepository`.
- `RunService.runsWithRunnableSteps()`: `tryLock` each run, read `hasRunnableSteps()`, leave out runs whose lock is held. Returns run ids.
- `RunService.tryClaim(runId, workerId, maxCount)` (called with 1): `tryLock`; on a busy or drained run returns empty; otherwise claims through the single change method so it saves and logs under the lock (D-051, D-061).
- A `tryLock` form of `withRunLock` / `changeRun` that keeps "one change method" (D-051): e.g. one private method parameterized by how the lock is taken.
- `DispatchService` (`application`): `lastServed` map, `AtomicLong` turn counter, the D-058 / design §5 pass loop; checks `workerId` and `maxCount` before any lock; never 404.
- A result type carrying `runId`, `stepId`, `attemptNumber` (name per glossary, for example `DispatchedStep`), and where it lives (`application` or `domain`).
- `POST /claims` in a new controller (likely `DispatchController`), its response DTO with `runId`, request DTO (reuse `ClaimRequest` or a new one).
- `ArchitectureTest`: T-54 Dispatch rule can now refer to `DispatchService.class`.
- Docs: STATUS codebase map and endpoint list at close; design §3 / §5 if the plan names the new port method.

## Test-plan rows in scope
- T-91 (U+A): two ready runs with 3 runnable steps each, one claim with `maxCount` 4 → steps alternate run-1, run-2, run-1, run-2; each run's steps in claim order; each item has its `runId`.
- T-92 (U): run A with 100 runnable steps, run B with 1; claims with `maxCount` 1 → B's step taken by the second claim (NFR-23).
- T-93 (U): three ready runs, one never served, two served at different times; repeated `maxCount` 1 → never served first, then least recently served; ties by `runId` (R-8).
- T-94 (C): one run's lock held by another thread; another run drained between being listed and being claimed → both passed over without waiting; the claim takes from the next run (NFR-2).
- T-95 (A): no run has a runnable step; no runs at all → `200 []`.
- T-96 (A): blank `workerId`; 129 characters; `maxCount` missing, 0, -1; a body with a `runId` → same codes as T-46 and T-47; `runId` ignored (D-038).
- T-97 (U): randomized, one thread, several runs, random claims from any run and completions → NFR-22 and NFR-23 hold.
- T-98 (C): threads mixing claims from any run, per-run claims and completions across runs → no step claimed twice; looping workers finish every run.
- Also touched: T-54 (ArchUnit) once `DispatchService` exists. Concurrency tests must pass 3 runs in a row.

## Risks and open questions
- **CONFLICT (possible, resolved), assessment vs D-058 / R-8.** The assessment's rule says "when multiple runnable steps are available, claim them in this order: higher priority first, lexicographically smaller stepId second". It does not scope this to one run. D-058 and R-8 say a claim from any run orders by turns (least recently served run first) and priority orders steps within a run only, so `POST /claims` can return a lower-priority step from run B before a higher-priority one from run A. One reading: the assessment's claim always takes a `runId`, so its rule is per run and `POST /claims` is an addition where the assessment is silent (this is how `tradeoffs.md` "Beyond the exercise" and D-053 treat it). The other reading: the rule is general, so any claim operation must follow it. D-053 says such a contradiction must go to the human.
  **Resolved by the human (2026-12-15): the rule is per run.** The assessment's claim always names a run, so its order rule applies within one run. `POST /claims` is an addition where the assessment is silent, and D-058 / R-8 stand as written: turns across runs, R-3 within each run. No doc changes, and no new decision entry, because no behaviour changes.
- **Gap: no port method lists runs.** Design §5 says `runsWithRunnableSteps()` "`tryLock`s each run", and design §3 lists the store's maps, but no doc names a `RunRepository` method that enumerates runs. The plan has to add one (name, return type, consistency guarantee) and say whether it needs a decision entry or only a design §3 line.
- **D-051 "one change method" vs `tryLock`.** `changeRun` is built on blocking `withRunLock`. `tryClaim` needs save-and-log under a `tryLock`. Adding a second change method would weaken D-051's protection. The plan should parameterize the existing method (lock or try-lock) rather than copy it.
- **T-94 determinism.** "Drained between being listed and being claimed" needs the drain to happen after `runsWithRunnableSteps()` returns and before `tryClaim`. With real threads this is a race. The test needs a seam (for example a `DispatchService` built over a `RunService` subclass or a hook between the two calls) or a two-phase setup. The plan should pick one that does not add production-only test hooks to `RunService`.
- **Tie-break "by `runId`" compares strings.** Run ids are `run-N` (D-015). String order puts `run-10` before `run-2`. Neither spec R-8 nor design §5 says whether ties use string order or the number. T-93 with more than 9 runs would expose it. The plan should state string order (matches `stepId`, simple) or ask.
- **Concurrent dispatch claims and NFR-23.** `lastServed` is updated outside any run lock (design §4). Two simultaneous `POST /claims` can read the same `lastServed` values and both serve the same run first. NFR-23 is stated for one waiting run and busy runs; the plan should say the guarantee holds for sequential claims, with T-97 single-threaded and T-98 checking only safety.
- **Partial result on a busy run.** A run listed as ready can become busy before `tryClaim`; it is skipped for that pass. If every listed run is busy, the claim returns `[]` even though work exists. Allowed by NFR-22 ("no other claim running at the same time"), but worth a line in the plan.
- **Where the turn-order rule lives.** AGENTS.md wants pure logic in `domain`, and design §3 puts the state in `DispatchService`. The ordering (lowest `lastServed`, never served = 0, ties by `runId`) is pure and could be a small `domain` comparator like `ClaimOrder`, with the map and counter in `DispatchService`. Plan decides; T-93 is labelled U, which fits either.
- **Test level U for application code.** T-91 to T-93 and T-97 are labelled U ("domain unit test, no Spring"), but `DispatchService` is in `application`. Plain JUnit with hand-built services (as `RunServiceClaimTest` does) keeps the "no Spring" part. `TestWorkflows` and `ReadinessOracle` are package-private in `domain`, so `application` tests need their own helpers or a small visibility change.
- **Cost of `runsWithRunnableSteps()`.** It `tryLock`s every run ever started, finished ones included (D-058 trade-off). Fine at NFR-9 sizes; T-107 (slice 06) measures it.
- **Response item type.** Spec §2.8 adds `runId` to each item. Whether the domain `ClaimedStep` gets a sibling type or `DispatchService` wraps it is a plan choice; `ClaimedStep` itself should not change, because the per-run response (§2.3) has no `runId`.
