---
slice: 03-claim
phase: research
git_commit: c492913
date: 2026-12-15
status: reviewed
---

# Research: 03-claim (claim runnable steps within one run)

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
Slice 02 left a `Run` aggregate that can only be created and summarised. Its `StepState` has getters only, and it tracks no dependencies, ready set or version. Locks live in a separate `RunLocks` map, following the superseded D-044. `RunService` has a read-only `withRunLock`, and `RunRepository` has no `save`. This slice adds:
- readiness tracking (`unmetDependencies`, a ready set sorted by `ClaimOrder`) and `Run.claim` (T1), D-054
- the single save-on-change `RunService` method, D-051
- the lock stored with the run, with `RunLocks` removed, D-057
- the platform-ownership ArchUnit rule, D-056
- `POST /runs/{runId}/claims` with its validation codes
- the first structured `step_transition` log line, NFR-14

The main risks are decisions no doc makes yet: the claim check order, when `Run.version` goes up, and where log escaping lives. Each must be settled in the plan. There is also one minor doc-to-doc conflict about a "finished run" check (see the first item under Risks).

## Relevant rules
- assessment, Claim Runnable Steps: input `runId`, `workerId`, `maxCount`. Returns up to `maxCount` ready steps, marks each `in_progress`, and includes `attemptNumber`. `maxCount` must be > 0. Claiming is atomic. Order: higher priority first, then the lexicographically smaller `stepId`. Invalid cases are unknown `runId`, blank `workerId` and `maxCount <= 0`.
- spec §1: glossary terms *Claim*, *Attempt*, *Runnable*, *Unmet dependencies*, *Ready set*. Use them in names.
- spec §2.3: request `{workerId, maxCount}`. The response is `200 [ {stepId, attemptNumber} ]` in claim order, possibly `[]`. Errors: `400 WORKER_ID_REQUIRED`, `400 ID_TOO_LONG`, `400 INVALID_MAX_COUNT` (missing or < 1, no upper limit), `404 RUN_NOT_FOUND`. A finished run gives `200 []`. **No check order is given.**
- spec §2 header and D-038: unknown fields are ignored on this endpoint, so the request record needs `@JsonIgnoreProperties(ignoreUnknown = true)`. An id in the URL wins over one in the body. D-048 rejects repeated fields, and D-030 rejects wrong types (both already global).
- spec §4.2: the codes `WORKER_ID_REQUIRED` (400), `ID_TOO_LONG` (400), `INVALID_MAX_COUNT` (400) and `RUN_NOT_FOUND` (404).
- spec R-1: runnable means `pending` with all dependencies `succeeded`.
- spec R-3: priority descending, then `stepId` ascending.
- spec R-5: `maxCount` >= 1.
- spec R-6 and NFR-1: claiming is atomic per run, and no step is claimed twice.
- spec NFR-14: one structured log line per state change, with `runId`, `stepId`, `workerId`, `attemptNumber`, old status and new status. Control characters are escaped (D-045).
- state-machine T1: `pending` → `in_progress`. `attemptCount += 1`, `lastWorkerId = workerId`, `attemptNumber = attemptCount`, and the step leaves the ready set.
- state-machine §2 (start): every step starts `pending`, `unmetDependencies` = the number of distinct dependencies, and the steps with 0 form the ready set.
- state-machine I-1 to I-3, I-6, I-7: must hold after a claim.
- state-machine I-10: in the ready set ⇔ `pending` and `unmetDependencies == 0`.
- state-machine I-11: `unmetDependencies` = the distinct dependencies that are not `succeeded`.
- state-machine §5: load → domain method → save under the run lock. The domain method applies everything or throws first.
- design §1 (platforms, D-056): three platforms, each one service plus the store only it uses. Run owns runs, their steps and ready sets, each run's lock and the `(workflowName, requestId)` index, and changes them through start, claim within one run, and complete. Calls go Dispatch → Run → Workflow. Run reads a definition only when a run starts and keeps a snapshot. An ArchUnit test checks that only the owning service uses a store (T-54). The layer diagram puts `ClaimOrder` in `domain`.
- design §3 (storage, D-057): `InMemoryRunRepository` holds a `ConcurrentHashMap<String, RunEntry>` by `runId`, where an entry holds the `Run` and its lock, created together. It also holds the idempotency map `(workflowName, requestId)` → `runId`, whose `computeIfAbsent` creates exactly one run "with its lock" (NFR-3). The repository stores the `Run` itself, not a copy, so it is only used under its lock (D-051). Nothing outside the aggregate holds references to its `StepState`s. `DispatchService`'s `lastServed` map is slice 05b, not this slice.
- design §2: `StepState` gets `unmetDependencies` and one method per transition that checks the current status. `Run` gets the ready set, `version`, `claim(workerId, maxCount)` and `hasRunnableSteps()`. `ClaimOrder` is a comparator and the one home of R-3.
- design §4: the lock is a `ReentrantLock` stored with the run, returned by `RunRepository.findLock(runId)`, and taken and released by `RunService`. Claim and complete go through one method built on `withRunLock` that also saves. A run lock is the only lock in the service.
- design §5 (readiness, claim within one run): the ready set is a `TreeSet` sorted by `ClaimOrder`. A claim takes the first `maxCount` steps and applies T1 to each, in O(k log n). A finished run's set is empty, so the claim returns `[]` "with no special case". The full scan stays in the tests as an oracle.
- design §7: log `event=step_transition runId=… stepId=… workerId=… attemptNumber=… from=… to=…` from the application layer, with SLF4J.
- D-002: `Run` carries a `version` field for later optimistic locking.
- D-003: one `ReentrantLock` per run, and no lock held across runs.
- D-007: a claim on a finished run is `200 []`.
- D-011: `attemptCount` counts claims, and `attemptNumber` equals the new `attemptCount`.
- D-012: `lastWorkerId` is set on every claim.
- D-014: duplicate dependencies count once. The stored definition is already de-duplicated (`StepDefinition.dependencies` is a `Set`).
- D-039: there is no upper limit on `maxCount`, so 500 is valid.
- D-045: a `workerId` over 128 characters is `ID_TOO_LONG`, checked right after the blank check. Control characters are escaped when logged.
- D-051: `withRunLock` does not save. One method on top of it saves, and claim must use it.
- D-054: readiness counters, the ready set and `ClaimOrder`. `hasRunnableSteps()` means the ready set is not empty. The full-scan oracle lives in tests.
- D-056: platform ownership, enforced by ArchUnit (T-54).
- D-057: the lock is stored with the run in one entry, created inside `createIfAbsent`, and found with `findLock`. An unknown `runId` creates nothing. `RunLocks` is removed.

## What already exists in the code
- `src/main/java/com/kjhaveri/scheduler/domain/Run.java:11-57`: the aggregate with `runId`, `requestId`, the definition snapshot and `stepStates` (a `TreeMap` keyed by `stepId`, line 18). The constructor (lines 21-28) makes every step `new StepState()`. `status()` (line 43) is always `RUNNING`. `summary()` is at lines 47-52. **Reused and extended:** the ready set, `unmetDependencies` filled in the constructor, `claim`, `hasRunnableSteps`, `version`.
- `domain/StepState.java:4-22`: package-private, with getters only for `status`, `attemptCount` and `lastWorkerId`. **Extend:** `unmetDependencies` and a T1 method that checks the step is `PENDING`.
- `domain/StepDefinition.java:12`: `dependencies` is an ordered, de-duplicated `Set`, so a step's count of distinct dependencies is `dependencies().size()` (D-014). Reused.
- `domain/StepStatus.java`, `domain/RunStatus.java`: complete and reused.
- `domain/RunSummary.java`: reused unchanged.
- `domain/RunRepository.java:7-24`: has `createIfAbsent` and `findById`. **Add** `save(Run)` (D-051) and `findLock(runId)` returning `Optional<Lock>` (D-057). `java.util.concurrent.locks.Lock` is allowed in `domain` (`java.*`).
- `domain/IdRules.java:12-20`: `checkRequestId`, with the package-private helpers `isMissing` (line 22) and `isTooLong` (line 26) and `MAX_LENGTH` 128 (line 6). **Add** `checkWorkerId` next to it, reusing `ID_TOO_LONG`.
- `domain/ErrorCode.java:9-16`: has no `WORKER_ID_REQUIRED` or `INVALID_MAX_COUNT` yet. **Add both.**
- `domain/DomainException.java`: reused.
- `persistence/InMemoryRunRepository.java:17-36`: two maps, `runsById` (line 17) and `runIdsByKey` (line 18). `createIfAbsent` (lines 21-31) puts the run in `runsById` inside `computeIfAbsent` before the key is published. **Change:** `runsById` becomes `ConcurrentHashMap<String, RunEntry>`, where each entry holds the run and its lock, created together in the same callback (D-057, design §3). `findLock` and `save` are added. `save` can stay a no-op apart from an existence check, because runs are stored by reference (D-051).
- `application/RunService.java:16-69`: `startRun` (lines 33-42) checks in D-049 order. `newRun` (lines 48-52) calls `locks.create` (D-044, superseded). The private `withRunLock` (lines 55-63) uses `RunLocks.find`, then `repository.findById`, and has no save. `runNotFound()` is at lines 65-68. **Change:** take the lock from `repository.findLock`, add the save-on-change method, and add `claim(runId, workerId, maxCount)` with logging.
- `application/RunLocks.java:12-26`: **to be removed** (D-057).
- `application/RunIdGenerator.java`, `application/StartedRun.java`: unchanged.
- `api/RunController.java:16-38`: has start and summary. **Add** `POST /runs/{runId}/claims`.
- `api/StartRunRequest.java:9-11`: the pattern for run request records: a record with `@JsonIgnoreProperties(ignoreUnknown = true)`. **Add** `ClaimRequest(String workerId, Integer maxCount)`. It must be the boxed `Integer`, so a missing value is `INVALID_MAX_COUNT` and not 0 or a parse error. **Add** a response record `ClaimedStepResponse(stepId, attemptNumber)`.
- `api/GlobalErrorHandler.java:33-45`: the single status table. **Add** `WORKER_ID_REQUIRED → 400` and `INVALID_MAX_COUNT → 400`. `GlobalErrorHandlerTest` already fails the build if one is missing.
- `api/JacksonConfig.java` and `src/main/resources/application.properties`: strict types apply to every endpoint, so `"maxCount": "2"`, `1.5` or a value out of `int` range is already `MALFORMED_REQUEST` (D-030). Reused as they are.
- `api/StatusNames.java`: not needed for the claim response, because it has no status.
- `src/test/java/com/kjhaveri/scheduler/ArchitectureTest.java:20-47`: holds T-01 and T-09. **Add the T-54 rules here.**
- `src/test/java/.../domain/RunTest.java:38-43`: a `workflow(...)` helper that builds definitions through the validator (D-042). Extend it with priorities and dependencies.
- `src/test/java/.../application/RunServiceLockTest.java:29,38,55` and `ConcurrentStartRunTest.java:37`: **both construct `RunService` with `new RunLocks()`**, and `RunServiceLockTest` takes the lock with `locks.find(runId)`. They must move to `repository.findLock` when `RunLocks` is removed.
- `src/test/java/.../application/ConcurrentStartRunTest.java`: the pattern for T-49: Spring-free service construction, a `CountDownLatch` start gate and `@RepeatedTest`.
- `src/test/java/.../api/RunApiTest.java:33-40`: a full `@SpringBootTest` with MockMvc and a shared context. Each test uses its own workflow name and reads the `runId` from the response. Use the same pattern for T-46 to T-48 and T-51.
- Logging: **no `step_transition` logging and no escaping helper exist yet.** The only logger is in `GlobalErrorHandler:27`.
- Production users of the repositories: only `RunService` imports `RunRepository` and only `WorkflowService` imports `WorkflowDefinitionRepository` (besides their in-memory implementations), so the T-54 rule should already pass for the current code.

## What this slice must add
- `domain/ClaimOrder`: the comparator for priority descending, then `stepId` ascending with `String.compareTo`.
- `domain/StepState`: `unmetDependencies`, and a claim (T1) method that requires `PENDING` and sets `IN_PROGRESS`, `attemptCount + 1` and `lastWorkerId`.
- `domain/Run`:
  - the constructor fills `unmetDependencies` and the ready set (a `TreeSet` sorted by `ClaimOrder`)
  - `claim(workerId, maxCount)` returns the claimed steps in order
  - `hasRunnableSteps()`
  - a `version` field
- `domain/ClaimedStep` (or a similar record): `stepId` and `attemptNumber`. The plan must also decide what the application layer needs for the log line.
- `domain/IdRules.checkWorkerId`, and the `ErrorCode` values `WORKER_ID_REQUIRED` and `INVALID_MAX_COUNT`. The plan decides where the `maxCount` check lives: in the domain (`Run.claim`, or a small rule next to `IdRules`) or in the application layer.
- `domain/RunRepository`: `save(Run)` and `findLock(runId)`.
- `persistence/InMemoryRunRepository`: a `RunEntry` per run holding the run and its `ReentrantLock`, created inside `createIfAbsent` (D-057, design §3), plus `findLock` and `save`. `RunService.newRun` stops creating the lock.
- `application/RunService`:
  - `withRunLock` uses `findLock`
  - one private method for changes that saves
  - `claim(runId, workerId, maxCount)`, which logs one `step_transition` line per claimed step with escaped client values
- `application/RunLocks`: deleted, and the two tests that use it updated.
- `api/ClaimRequest`, `api/ClaimedStepResponse`, and `RunController` gets `POST /runs/{runId}/claims`.
- `api/GlobalErrorHandler`: two new status rows.
- `ArchitectureTest`: the T-54 rules (D-056).
- Tests T-40 to T-54, plus a full-scan oracle helper in test code (D-054). T-104 reuses it in slice 06.

## Test-plan rows in scope
- T-40 (U): the first claim on a new run returns only steps with no dependencies.
- T-41 (U): mixed and equal priorities come out priority descending, then `stepId` ascending.
- T-42 (U): `maxCount` smaller than the runnable count truncates. Larger, including 500 (D-039), returns fewer. Nothing runnable while running returns `[]`.
- T-43 (U): a claimed step is `in_progress` with `attemptCount` 1, `lastWorkerId` set and `attemptNumber` 1.
- T-44 (U): a second claim while steps are `in_progress` does not return them.
- T-45 (U): a step whose dependency has not `succeeded` is not returned.
- T-46 (A): `maxCount` missing, 0 or -1 gives `400 INVALID_MAX_COUNT`.
- T-47 (A): a blank `workerId` gives `400 WORKER_ID_REQUIRED`. 129 characters gives `400 ID_TOO_LONG`.
- T-48 (U+A): an unknown run gives `404 RUN_NOT_FOUND`, and no lock or entry is created (D-057).
- T-49 (C): 50 threads claim on one run with many runnable steps. No step is returned twice, and the total equals the runnable count. Run it 3 times, as AGENTS.md asks.
- T-50 (U): `a10`, `a2`, `B` at equal priority come out as `B`, `a10`, `a2`.
- T-51 (A): the exercise's example body with `runId` in it gives 200 and the same result as without it.
- T-52 (U): a new run's ready set is exactly the steps with no dependencies. A repeated dependency counts once (`unmetDependencies` 1).
- T-53 (U): claiming until nothing is runnable empties the ready set step by step. I-10 and I-11 hold after every claim, and `hasRunnableSteps()` ends false.
- T-54 (U): ArchUnit checks that only `WorkflowService` uses `WorkflowDefinitionRepository`, only `RunService` uses `RunRepository`, and `RunService` and `WorkflowService` never depend on `DispatchService`.

Related rows not in scope, which the plan should keep in mind:
- T-104 (slice 06): randomized invariants against the oracle. Build the oracle so it can be reused.
- T-106 (slice 06): captured logs and a `workerId` with a line break. The log line and escaping are built now (NFR-14 and D-045 are in this slice's read list), but tested formally there.

## Human decisions (2026-12-15, after research review)
The human reviewed the conflict and risks below and chose:
1. **Finished run: no special case.** Design §5 holds: a finished run's ready set is empty, so `Run.claim` returns `[]` with no status check. Resolved in this branch by a doc fix to `slices.md` (03 "Not doing", 05 "Delivers"). Behaviour is unchanged (D-007, D-054), so there is no new decision entry. Slice 05 tests it with T-87.
2. **Claim check order: the run first.** Run exists (`404 RUN_NOT_FOUND`, from `findLock`, before locking) → `workerId` present (`400 WORKER_ID_REQUIRED`) → `workerId` length (`400 ID_TOO_LONG`) → `maxCount` >= 1 (`400 INVALID_MAX_COUNT`), then take the lock. This matches D-017 and D-049. **The plan adds a decision entry** (next free id, D-059) and updates spec §2.3, test-plan and tradeoffs as it lists.
3. **`Run.version`: inside `Run`, on real changes only.** Each domain method that changes state adds 1 once per call. A claim that returns `[]` leaves it unchanged. A future database adapter remembers the version it loaded and compares against that. **The plan adds a decision entry** (D-060) and updates design §2 and §8.1 and tradeoffs as it lists.
4. **Log escaping: a helper in `application`.** A small package-private helper next to the logging escapes control characters (`\n`, `\r`, others as `\uXXXX`) in every client value of the `step_transition` line. It keeps design §7's `key=value` format, and `domain` stays free of I/O. D-045 already requires the escaping, so no decision entry is needed. Built now, formally tested in slice 06 (T-106), and the plan should add one basic test here.

Smaller risks, taken as recommended: keep `hasRunnableSteps()` (D-054, T-53). Add one test with a recording `RunRepository` double that checks a claim calls `save` once (D-051). Match `DispatchService` by name in T-54, and leave the `persistence` implementations out of the ownership rules. Check T-48 through `findLock` and `findById` returning empty. Make `maxCount` a boxed `Integer`. Leave STATUS.md to `/close-slice`.

## Risks and open questions
- **CONFLICT (minor, doc vs doc): a special case for a finished run. RESOLVED, see Human decisions 1.**
  - `slices.md` 03-claim says under "Not doing": "Claim-on-finished-run returns `[]` once run status exists for real; the check can be written now and fully tested in slice 5." `slices.md` 05 also lists "claim on finished run returns `[]`" under Delivers.
  - `design.md` §5 (Readiness) says: "A finished run's set is always empty, so a claim on it returns `[]` with no special case (D-007)."
  - So one doc implies an explicit check and the other says none is needed. Commit `c492913` edited the 03-claim entry but left this note as it was. I have not resolved this. My reading is that design §5, which comes from the later decision D-054, is the intended behaviour, and the slices.md notes are left over from before D-054. But the human should confirm, and slices.md may need a one-line fix.
- **Claim check order is undecided.** Spec §2.3 lists the errors but not which wins, for example for an unknown run with a blank `workerId`. The precedents are D-017 for completion (run exists first, then input) and D-049 for start (workflow exists first, then `requestId`). Both put "not found" first. The plan needs a new decision entry. It should also say where `maxCount` is checked relative to `workerId`, because T-46 and T-47 test them separately but a request can break both.
- **When `Run.version` goes up** is not stated in any doc (as handoff 02 says). Options:
  - every save through the change method
  - only when a domain method actually changes something, so a claim that returns `[]` leaves it unchanged
  - inside the `Run` methods or in `RunService`

  Inside `Run` keeps the domain the owner of its state, and "only on an actual change" matches optimistic locking (§8.1). This needs a decision entry.
- **The `version` getter has no consumer yet** (YAGNI). It may need to be exposed only to tests. D-002 and design §2 require the field anyway.
- **`hasRunnableSteps()` has no production caller until slice 05b.** It is still listed as a deliverable (slices.md 03, D-054), and T-53 uses it.
- **No test can see a forgotten save in memory** (D-051 trade-off, handoff 02). The plan could add a test with a recording `RunRepository` double that checks claim calls `save` once. That is cheap and stays within scope.
- **Log escaping (D-045, NFR-14):** no helper exists. Decide where it lives. `application` is likely, because logging is in the application layer and `domain` must stay free of I/O. Its formal test is T-106 in slice 06.
- **The T-54 rule names `DispatchService`, which does not exist until 05b.** The rule must match by name, not by class literal. Also check that it doesn't fail because no class matches, which ArchUnit reports as an error for empty `should` sets in some configurations. The "only X uses the repository" rules must leave out the implementing classes in `persistence`. `RunService` calling `WorkflowService` is allowed (Run → Workflow), so the rule targets repository types only, not services.
- **T-48 at level U:** "no lock or entry is created" is checked at the repository or service level. Today `RunRepository` has no way to count entries, so the test may need `findLock(unknown)` and `findById(unknown)` to both be empty after the call, rather than inspecting maps.
- **`maxCount` binding:** the request field must be `Integer`, so a missing or `null` value reaches validation as `null` and becomes `INVALID_MAX_COUNT`, not `MALFORMED_REQUEST`. A JSON `null` for `workerId` must give `WORKER_ID_REQUIRED` (`IdRules.isMissing` already treats `null` as missing).
- **Domain pre-check for atomicity (state-machine §5):** `Run.claim` must validate before changing anything. If the `maxCount` and `workerId` checks live in the domain, they must run before the first T1.
- **STATUS.md is slightly stale (doc vs repo, not a design conflict):** it says slice 02 is "PR open, tag on merge", but the `slice-02` tag exists and the slice 02 work is on `main`. `/close-slice 03-claim` rewrites STATUS.md anyway.
- **Baseline:** STATUS.md reports 243 green tests. The code has not changed since `d34171f`, because `c492913` changed only `docs/STATUS.md` and `docs/slices.md`. I did not re-run the tests in this read-only phase.
