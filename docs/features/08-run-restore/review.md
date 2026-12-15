# Review: slice 08-run-restore (D-072)

Independent review of `main...slice-08-run-restore` (one commit, `34e225f`).

The command was run as `/review-slice slice-08-rehydration`. No slice, branch or folder by that name exists. `docs/slices.md`, `docs/STATUS.md` and the branch all call this slice `08-run-restore`, so this file sits at `docs/features/08-run-restore/review.md`, where `/close-slice 08-run-restore` will look for it.

## Verdict
**No must-fix items.** Nothing contradicts `docs/assessment.md`. The change supports its line 28: a database-backed implementation should be straightforward to add later. No API behaviour changes. Every test-plan row for the slice (T-113 to T-116, and the T-48 update) has a test that checks the outcome. One correctness gap in `Run.restore` is listed as should fix: it accepts some unreachable states, which the docs say it rejects.

## Test run
- `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`: **841 tests, 0 failures, 0 errors, 0 skipped.** BUILD SUCCESS, with the JaCoCo gate and ArchUnit included. The three `ERROR` log lines come from `GlobalErrorHandler` tests that are expected to log.
- I ran `ConcurrentStressTest`, `InMemoryRunRepositoryTest`, `SnapshotStoreTest`, `RunRestoreTest` and `RunRandomizedTest` 3 more times. All passed each time.

## Must fix
None.

## Should fix

### S-1 `Run.restore` accepts a `failed` or retried `pending` step whose dependencies have not all succeeded
**Fixed after review:** `checkStoredStep` now requires every dependency to have succeeded for any step with an attempt, and T-114 has both cases.

`src/main/java/com/kjhaveri/scheduler/domain/Run.java:126-138`

D-072 says `restore` checks that the stored state "could have been reached". The Javadoc at `Run.java:72-80` and the README say the same ("rejects any state the rules could not have produced"). The dependency check (I-4) runs only for `IN_PROGRESS` and `SUCCEEDED`. But any step with `attemptCount >= 1` was claimed, so all its dependencies had succeeded by then (T1 guard), and `succeeded` is terminal. That also covers `FAILED` (attempts == maxAttempts ≥ 1) and `PENDING` after a retry. The I-5 check at `Run.java:138` catches a `failed` or `blocked` dependency, but not a `pending` or `in_progress` one.

How it breaks: in `RunRestoreTest`'s definition, store `a = in_progress (1, w)`, `c = failed (1, w)`. `restore` accepts it. When `a` later completes with `success`, `Run.complete` calls `checkCanCountDependencySucceeded` on `c` (`StepState.java:121-129`). That check throws `IllegalStateException` because `c` is `failed`. The call changes nothing (good, per the AGENTS.md lesson), but `a` can then never complete: every retry returns 500, and the run stays stuck. A corrupt row should fail on load with the run's id, not later on an unrelated step.

Suggested fix: in `checkStoredStep`, require `allDependenciesSucceeded` whenever `attempts >= 1`, not only for `IN_PROGRESS`/`SUCCEEDED`. Add T-114 cases for "failed with a dependency not succeeded" and "pending after a retry with a dependency not succeeded".

### S-2 The slice skipped the research, plan and progress phases and their commits
AGENTS.md ("Workflow" and "Git and GitHub rules") asks for research → plan → implement → review → close, each committed on the branch. This branch has one commit (`34e225f`). It holds the decision, the doc updates, the code and the tests. There is no `docs/features/08-run-restore/` folder, and no `research.md`, `plan.md` or `progress.md`. So I could not check the code against a plan, as step 1 of the review asks. I reviewed it against D-072, the slice entry in `slices.md` and the test plan instead. The human decides whether to accept this for a post-submission slice. If accepted, `handoff.md` should say so, and so should the slices row in `STATUS.md`.

### S-3 T-115's "exercise's example" is only the failure variant
**Fixed after review:** `exerciseExample` now runs the success path to `succeeded`; the failure path is `exerciseFailureVariant`.

`src/test/java/com/kjhaveri/scheduler/application/SnapshotStoreTest.java:41-66`

T-115 lists "the exercise's example and failure variant". The single test, `exerciseExample`, runs only the failure path (`validate-schema` fails twice, then two steps are blocked), even though its display name names both. The success path (spec §6 example, run ends `succeeded`) is covered only indirectly, through the random seeds. Add the success walk-through, or rename the test and narrow the T-115 row.

## Nits

### N-1 `restore` can throw `NullPointerException` instead of the documented `IllegalArgumentException`
**Fixed after review:** `restore` rejects a missing definition (T-114), and design §8.1 says the adapter rebuilds the definition through `DefinitionValidator`.

`Run.java:81-107`. A snapshot with a `null` definition, or a definition whose step depends on an unknown step, fails with an NPE from `stored.get(dependency).status()` (`Run.java:101`, `:120-124`) or from `definition.steps()`. The message does not name the run. `WorkflowDefinition` has a public constructor and does not validate itself (`WorkflowDefinition.java:6`: "Only `DefinitionValidator` creates it"). So a future adapter that builds the definition from JSON without the validator hits this case. Either check `definition != null` in `restore`, or say in design §8.1 that the adapter must rebuild the definition through `DefinitionValidator`.

### N-2 `afterSave` runs before the commit in a database adapter
**Fixed after review:** design §8.1 and the `update` Javadoc say `afterSave` runs before `COMMIT`, and what a failed commit leaves behind.

`RunRepository.java:46-54`. The Javadoc says `afterSave` runs "still under the lock" after storing. In the PostgreSQL design (§8.1), that point is before `COMMIT`. A failed commit would leave `step_transition` log lines for a change that never happened. This is harmless in memory. D-072's trade-off, or design §8.1, should say whether `afterSave` runs before or after commit.

### N-3 The snapshot store's lock and row can be briefly out of step
**Fixed after review:** `inTransaction` finds the run by its row, and the lock is put first.

`src/test/java/com/kjhaveri/scheduler/application/SnapshotRunRepository.java:33-36, 68-81`. `createIfAbsent` puts the lock before the row, and `inTransaction` checks only the lock. If a `read` lands between the two puts, it calls `Run.restore(null)`. Today nothing reaches a run id before `createIfAbsent` returns, so this cannot happen. Checking `rowsById` in `inTransaction`, or putting the row first, would make the test store match its "shaped like a database adapter" Javadoc.

### N-4 Stale decision reference in design §3
**Fixed after review.**

`docs/design.md:51` still heads the in-memory store's bullet with "(D-057, from slice 03)". D-057 is now superseded. Add D-072 there.

### N-5 Weak check in a T-114 case name
**Fixed after review:** comment added.

`RunRestoreTest.java:128` "I-5 pending with a failed dependency" sets `a = failed` and relies on `b` and `c` staying `pending`. That is correct, but the name describes the broken step (`b`), and the replacement shown is `a`. A short comment would make the case easier to read.

## Checklist
| Check | Result |
|---|---|
| Test-plan rows T-113 to T-116, T-48 update | All present, and they check outcomes. T-113: `RunRestoreTest` and `RunRandomizedTest.check` (`RunRandomizedTest.java:127-136`). T-114: `RunRestoreTest.brokenSnapshots` and `restoreRejectsBrokenIdentity`, with the gap from S-1. T-115: `SnapshotStoreTest`, with the note from S-3. T-116 and T-48: `InMemoryRunRepositoryTest.java:38-140` |
| Spec / state machine: transitions, guards, error codes, HTTP status, check order | Unchanged. `claim` and `complete` still check `RUN_NOT_FOUND` first, then the input, before any lock (D-059, D-017): `RunService.java:84-90, 123-128`. Under WAIT, empty → `RUN_NOT_FOUND`; under SKIP, empty → `[]` (`RunService.java:183-188`) |
| Assessment (D-053) | No contradiction. The change supports line 28 |
| Invariants I-1 to I-9 | Running code cannot break them: the domain methods are unchanged, except that the constructor now builds the ready set from the given states (`Run.java:42-62`, I-10 kept by the `PENDING &&` guard). `restore` enforces I-1 to I-6 and I-9, with the gap from S-1 |
| Concurrency (D-003) | Every read and change goes through `InMemoryRunRepository.withLock` (`InMemoryRunRepository.java:74-90`), with unlock in `finally`. `afterSave`, and so the D-061 log order, runs under the lock. `exists` before `update` is safe because runs are never removed |
| AGENTS design rules | `domain` imports only `java.*` (ArchUnit green). `LockMode` moved into the port, a real boundary. No logic in controllers, no new single-implementation abstraction. `findLock` is public for tests only, and that is documented (design §3, D-072 trade-off) |
| Readability | Glossary names are kept. Test names read as specifications and carry their test IDs |
