---
slice: 05b-claim-any-run
phase: plan
based_on: docs/features/05b-claim-any-run/research.md
git_commit: e92e46b
date: 2026-12-15
status: draft
---

# Plan: Claim from any run

## Overview
Workers can claim from any run with `POST /claims` (spec §2.8). Ready runs take turns, one step per turn, least recently served first, with never-served runs first (R-8, D-058). Steps within one run still come in claim order (R-3). A busy run is skipped, never waited for (NFR-2). The Run platform gains two `tryLock` operations, `runsWithRunnableSteps()` and `tryClaim`. A new `DispatchService` owns the turn order and uses only `RunService` (D-056).

## Current state
- `application/RunService.java:62-73` `claim`: checks run, `workerId`, `maxCount` (D-059), then `changeRun` with one `pending → in_progress` log line per claimed step.
- `RunService.java:113-122` `changeRun`: the single change method (D-051), save then log under the lock (D-061). Built on `withRunLock` (`:125-133`), which uses blocking `lock()`. No `tryLock` path exists.
- `domain/RunRepository.java:8-35`: `createIfAbsent`, `findById`, `findLock`, `save`. **No method lists runs.**
- `persistence/InMemoryRunRepository.java:19`: `entriesById` is a `ConcurrentHashMap`, so its key set can back a listing.
- `src/test/.../application/RecordingRunRepository.java`: test-only second implementation of the port; must implement any new method.
- `domain/Run.java:77-91` `claim(workerId, maxCount)` and `:145-147` `hasRunnableSteps()` (O(1), `false` for a finished run). Reused unchanged.
- `domain/ClaimedStep.java`: `(stepId, attemptNumber)`, no `runId`. Stays as is: the per-run response (§2.3) has no `runId`.
- `api/RunController.java:35-41`: per-run claim endpoint. `api/ClaimRequest.java`: `{workerId, maxCount}`, unknown fields ignored. `api/ClaimedStepResponse.java`: `{stepId, attemptNumber}`.
- `src/test/.../ArchitectureTest.java:71-76`: the T-54 Dispatch rule matches `DispatchService` by simple name, because the class did not exist yet.
- `TestWorkflows` and `ReadinessOracle` are package-private in `domain`; `application` tests build workflows from `StepDefinitionDraft` directly (as `RunServiceClaimTest` does).
- Research CONFLICT (assessment claim order vs R-8) is resolved by the human: the assessment's order rule is per run.

## What we're NOT doing
- Long polling, leases, priority across runs (slices.md "Not doing", design §8).
- Any change to the per-run claim (§2.3), complete (§2.4), summary, or their responses. `ClaimedStep` and `ClaimedStepResponse` are unchanged.
- A Run-platform list of unfinished runs. `runsWithRunnableSteps()` looks at every run, finished ones included (D-058 trade-off). Timing with 1,000 ready runs is T-107, slice 06.
- Cleaning up `lastServed` entries for finished runs. The map grows by one entry per run served, like the run store itself (D-002).
- A dispatch-wide lock to make concurrent claims from any run see each other's turns (see proposed D-065).
- Golden scenarios, the stress test T-103, the randomized invariant test T-104, metrics (slice 06).
- Making `TestWorkflows` or `ReadinessOracle` public. `application` tests use small local builders.

## Approach
Three layers, following design §1, §4 and §5.

**Run platform (`RunService`).** The lock handling becomes one private method with a lock mode: `WAIT` takes `lock()`, `SKIP` takes `tryLock()` and gives up on a busy run. `withRunLock` (read) and `changeRun` (change, save, log) both take the mode, so there is still exactly one change method (D-051). Existing callers pass `WAIT` and keep their behaviour. Two new public methods:
- `List<String> runsWithRunnableSteps()`: for each id from the new port method `RunRepository.runIds()`, read `hasRunnableSteps()` under `SKIP`; a busy run is left out. Reads only, never saves.
- `List<ClaimedStep> tryClaim(String runId, String workerId, int maxCount)`: `changeRun` under `SKIP` with `run.claim(workerId, maxCount)` and the same log lines as `claim`. A busy run gives `[]` without waiting. A drained run gives `[]` (the claim saves and logs nothing new, version unchanged, D-060). An unknown `runId` gives `[]`, never `404` (runs are never removed, so dispatch never meets one).

The log-line mapping in `claim` moves to a private `claimLogLines(runId, workerId, claimed)` shared by `claim` and `tryClaim`.

**Port.** `RunRepository.runIds()` returns every stored run id as a new unmodifiable list. It is weakly consistent: a run created during the call may or may not be in it. `InMemoryRunRepository` copies `entriesById.keySet()`. `RecordingRunRepository` delegates.

**Dispatch platform (`application/DispatchService`).** Holds `ConcurrentHashMap<String, Long> lastServed` and `AtomicLong turnCounter` (design §3), depends only on `RunService`. `claim(workerId, maxCount)`:
1. `IdRules.checkWorkerId(workerId)`, then `Run.checkMaxCount(maxCount)`: same codes and order as §2.3 minus the run check. No lock is taken before they pass. Never `404`.
2. `runService.runsWithRunnableSteps()`, sorted by `lastServed` (missing = 0), ties by `runId` with `String.compareTo` (proposed D-064). The sort is a private static comparator in `DispatchService`: it reads Dispatch's own data, so it lives with it (design §3); it is one method with one reason to change.
3. Pass over the list: `runService.tryClaim(runId, workerId, 1)`. A run that gives a step gets `lastServed = turnCounter.incrementAndGet()`, written after `tryClaim` returns, so outside any run lock (design §4). Runs that gave nothing are dropped from later passes.
4. Repeat passes over the runs that gave a step, in the same order, until `maxCount` steps or a pass claims nothing.
5. Return `List<DispatchedStep>` in the order claimed.

`DispatchedStep(String runId, String stepId, int attemptNumber)` is a record in `application`, next to `StartedRun`: it combines a run id with a domain `ClaimedStep`, which is application-level assembly, not a domain rule.

**API.** New `api/DispatchController` with `POST /claims`, taking `DispatchService` only. It reuses `ClaimRequest` (same body, unknown fields ignored, so a `runId` in the body is ignored, D-038); its Javadoc is widened to name both endpoints. New `api/DispatchedStepResponse(runId, stepId, attemptNumber)`. No new error codes; `GlobalErrorHandler` is unchanged.

## Phase 1: Run platform: list runs, `runsWithRunnableSteps`, `tryClaim`
**Changes**
- `domain/RunRepository.java`: add `List<String> runIds()` with the Javadoc above.
- `persistence/InMemoryRunRepository.java`: `return List.copyOf(entriesById.keySet());`
- `src/test/.../application/RecordingRunRepository.java`: delegate `runIds()`.
- `application/RunService.java`:
  ```java
  private enum LockMode { WAIT, SKIP }

  /** Read only (D-051). Empty only under SKIP, when another thread holds the lock. */
  private <T> Optional<T> withRunLock(String runId, LockMode mode, Function<Run, T> operation)

  /** The only way to change a run (D-051): change, save, log under the lock (D-061). */
  private <T> Optional<T> changeRun(String runId, LockMode mode, Function<Run, T> change,
                                    Function<T, List<String>> logLines)
  ```
  Under `WAIT` an unknown run still throws `RUN_NOT_FOUND`; existing callers use `WAIT` and `.orElseThrow()` (never empty). Under `SKIP`, an unknown run or a held lock gives `Optional.empty()`. Add `runsWithRunnableSteps()` and `tryClaim(...)` as in Approach; extract `claimLogLines`.

**Tests first**
- `persistence/InMemoryRunRepositoryTest`: `runIds()` is empty for a new store, lists every started run, and is unmodifiable (supporting).
- New `application/RunServiceTryClaimTest` (plain JUnit, hand-built services, no Spring):
  - `runsWithRunnableSteps()` lists only runs with a runnable step; a drained run and a finished run are left out; empty store gives `[]` (supporting T-95).
  - T-94 (Run part): `runsWithRunnableSteps()` leaves out a run whose lock another thread holds, and returns within a timeout (lock held on a helper thread with a latch, as in `RunServiceLockTest`).
  - T-94 (Run part): `tryClaim` on a run whose lock another thread holds returns `[]` within a timeout and changes nothing (summary and version unchanged after release).
  - `tryClaim(runId, w, 1)` claims the first step in claim order, saves once (`RecordingRunRepository.saves`), and logs one `pending → in_progress` line (supporting NFR-14, D-061).
  - `tryClaim` on a drained run returns `[]`, version unchanged; on an unknown run id returns `[]` and creates no lock or entry.
- Existing `RunServiceClaimTest`, `RunServiceLockTest`, `RunServiceLogTest`, `ConcurrentClaimTest` stay green unchanged (the `WAIT` path behaves as before).

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `changeRun` is still the only method that calls `repository.save`
- [ ] No `RunService` change depends on Dispatch

## Phase 2: `DispatchService`, turn order and passes
**Changes**
- New `application/DispatchService.java` (`@Service`, package-private constructor taking `RunService`), as in Approach.
- New `application/DispatchedStep.java` record.
- `src/test/.../ArchitectureTest.java`: the T-54 Dispatch rule refers to `DispatchService.class` instead of a simple name; remove the "arrives in slice 05b" comment.

**Tests first**
- New `application/DispatchServiceTest` (plain JUnit, no Spring; local builder for `StepDefinitionDraft` workflows):
  - T-91 (U): two ready runs with 3 runnable steps each (distinct priorities), one claim with `maxCount` 4 → run-1, run-2, run-1, run-2; each run's steps in claim order; each item carries its `runId`.
  - T-92: run A with 100 runnable steps, run B with 1; claims with `maxCount` 1 → B's step comes in the second claim.
  - T-93: runs X and Y served at different times by earlier claims, then run Z started (never served); repeated `maxCount` 1 claims → Z, X, Y, Z, X, Y.
  - T-93 (ties): two never-served ready runs → the smaller `runId` first; with ten runs where only `run-10` and `run-2` are ready (the rest drained through the per-run claim, which leaves `lastServed` alone) → `run-10` first (`String.compareTo`, proposed D-064).
  - T-95 (U): no runs → `[]`; runs that are all drained or finished → `[]`.
  - T-96 (U): blank `workerId` → `WORKER_ID_REQUIRED`; 129 characters → `ID_TOO_LONG`; `maxCount` null, 0, -1 → `INVALID_MAX_COUNT`; blank `workerId` with `maxCount` 0 → `WORKER_ID_REQUIRED` (order); no step changed by a rejected claim.
  - Passes: `maxCount` larger than all runnable steps returns every runnable step once and stops (a pass that claims nothing ends the loop); a run that runs dry in pass 1 is not tried in pass 2.
  - T-97: randomized, one thread, fixed seeds (for example 200 seeds, seed in the failure message). Several runs from small random DAGs; random mix of claims from any run (random `maxCount` 1–5) and completions (random success / failure) of claimed steps. After each claim:
    - NFR-22: if `runsWithRunnableSteps()` was non-empty just before, the claim returned at least one step.
    - NFR-23: an oracle replays the turns in order. For each run that is ready and waiting, it counts turns given to every other run since it last got a turn (or became ready); no count may reach 2. A run's count is cleared when it gets a turn or stops being ready.
- `ArchitectureTest` T-54 passes with the class reference.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] `DispatchService` depends only on `RunService` and domain types (T-54 and the existing store rules)
- [ ] `lastServed` is written only after `tryClaim` returns

## Phase 3: Concurrency
**Changes**
- None to production code expected. If a test shows a race in Phase 1 or 2 code, stop and report (AGENTS.md).

**Tests first**
- New `application/ConcurrentDispatchTest` (real threads, `CountDownLatch` start gate, timeouts on every wait):
  - T-94 (busy at listing): runs A, B, C ready; a helper thread holds A's lock; a claim from any run with `maxCount` 1 on the test thread returns within a timeout with a step from B; A unchanged after release.
  - T-94 (drained between listed and claimed): a test-only `RunService` subclass in the test package overrides `runsWithRunnableSteps()` to call `super`, then drain run A through `super.claim(...)` before returning. The claim from any run passes over A and takes from B. No hook is added to production code.
  - T-94 (busy between listed and claimed): the same subclass, but after listing it makes a helper thread take A's lock and waits until it holds it. The claim returns within a timeout with a step from B.
  - T-98: several runs (chains, diamonds, independent steps; some with `maxAttempts` > 1); worker threads loop, each turn picking a claim from any run or a per-run claim of a random run, then completing what they claimed with random success or failure, until every run is finished. Every `(runId, stepId, attemptNumber)` claimed is recorded in a concurrent set and must be new (no step claimed twice); at the end every run is `succeeded` or `failed`, and its summary is consistent (no `pending` or `in_progress` step).
- Run `./mvnw test -Dtest='ConcurrentDispatchTest'` 3 times in a row, plus the full suite.

**Success criteria**
- [ ] `./mvnw test` green, `ConcurrentDispatchTest` green 3 runs in a row
- [ ] No test waits without a timeout

## Phase 4: `POST /claims`
**Changes**
- New `api/DispatchController.java`: `@PostMapping("/claims") List<DispatchedStepResponse> claim(@RequestBody ClaimRequest request)`.
- New `api/DispatchedStepResponse.java`: `record DispatchedStepResponse(String runId, String stepId, int attemptNumber)` with `from(DispatchedStep)`.
- `api/ClaimRequest.java`: Javadoc names both `POST /runs/{runId}/claims` and `POST /claims`; for `POST /claims` a body `runId` is ignored (D-038).

**Tests first**
- New `api/DispatchApiTest` (`@SpringBootTest` + MockMvc, like `ClaimApiTest`). It needs an empty store, so it uses `@DirtiesContext(classMode = BEFORE_EACH_TEST_METHOD)`; run ids then start at `run-1` in each test.
  - T-91 (A): two runs of 3 runnable steps, `maxCount` 4 → strict JSON `[{runId: run-1, …}, {runId: run-2, …}, …]` alternating, each run's steps in claim order, `attemptNumber` 1.
  - T-95 (A): no runs at all → `200 []`; runs with nothing runnable → `200 []`.
  - T-96 (A): blank `workerId` → `400 WORKER_ID_REQUIRED`; 129 characters → `400 ID_TOO_LONG`; `maxCount` missing, 0, -1 → `400 INVALID_MAX_COUNT`; a body with `"runId": "run-2"` claims from `run-1` when it is first in turn (the `runId` is ignored, D-038); a body with an unknown `runId` is still `200`, never `404`.
  - A claimed step is `in_progress` in `GET /runs/{runId}` (supporting: §2.8 "each claimed step changes as in §2.3").

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Spec §2.8 response example shape matches exactly
- [ ] Docs touched at close, not now: STATUS codebase map and endpoint list; design §3 / §4 lines for `runIds()` and the lock mode once D-063 is approved

## Decisions needed or made
Proposed, for the human to approve before `/implement-slice`. None changes the assessment.

- **D-063 (proposed): The Run store lists its run ids, and one lock method has a wait mode and a skip mode.** `RunRepository.runIds()` returns every run id, weakly consistent (a run created during the call may be missing; the next claim sees it). `RunService` keeps one read method and one change method, each taking `WAIT` (`lock()`) or `SKIP` (`tryLock()`), so `tryClaim` saves and logs through the same code as `claim` (D-051, D-061). *Why:* design §5 needs `runsWithRunnableSteps()` to see every run, and no doc names the port method; a separate `tryLock` change method would weaken D-051's "one change method". *Affects:* design.md §3 and §4, tradeoffs.md. **Recommend: approve.**
- **D-064 (proposed): Ties in turn order compare `runId` as text.** Two never-served runs are ordered by `String.compareTo` on `runId`, so `run-10` comes before `run-2`, the same rule as `stepId` in R-3. Ties can only happen between never-served runs, because every turn gets a new counter value. *Why:* R-8 and design §5 say "ties by `runId`" without saying how. Text order needs no knowledge of the `run-N` format (D-015). *Alternative:* compare the number in `run-N`, which ties dispatch to the id format. *Affects:* spec.md R-8, design.md §5, test-plan.md T-93, tradeoffs.md. **Recommend: text order.**
- **D-065 (proposed): Turn order and NFR-23 hold between claims from any run that do not overlap.** Two claims from any run at the same moment can read the same `lastServed` values and both serve the same run first, so a run can get two turns while another waits. Safety is unaffected: each step is still claimed once, under its run lock. *Why:* NFR-23 already allows an exception for a busy run but not for stale turn order; making overlapping claims see each other would need a second, dispatch-wide lock, which design §4 rules out ("a run lock is the only lock in the service"). T-97 checks NFR-22 and NFR-23 single-threaded; T-98 checks only safety. *Affects:* spec.md NFR-23, design.md §4 and §5, test-plan.md T-97 and T-98 (wording), tradeoffs.md. *In production:* `FOR UPDATE SKIP LOCKED` on Dispatch's `run_turn` rows makes overlapping claims skip each other's chosen runs (design §8.1). **Recommend: approve.**

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-54 | 2 | `ArchitectureTest` (Dispatch rule now refers to `DispatchService.class`) |
| T-91 | 2, 4 | `DispatchServiceTest` (U), `DispatchApiTest` (A) |
| T-92 | 2 | `DispatchServiceTest` |
| T-93 | 2 | `DispatchServiceTest` |
| T-94 | 1, 3 | `RunServiceTryClaimTest` (Run part), `ConcurrentDispatchTest` |
| T-95 | 2, 4 | `DispatchServiceTest` (U), `DispatchApiTest` (A) |
| T-96 | 2, 4 | `DispatchServiceTest` (U), `DispatchApiTest` (A) |
| T-97 | 2 | `DispatchServiceTest` |
| T-98 | 3 | `ConcurrentDispatchTest` |
