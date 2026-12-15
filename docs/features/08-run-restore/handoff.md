# Handoff: 08-run-restore (run restore and store-owned locking)

Written at close. A post-submission slice (D-072): it makes "a database adapter replaces the in-memory one without touching the domain" true. No API behaviour changed.

**Process note (review S-2, accepted by the human):** this slice skipped the research, plan and progress phases. The code, the decision and the doc updates landed as one commit (`34e225f`), straight from a post-submission evaluation. There is no `research.md`, `plan.md` or `progress.md`. The review checked the code against D-072, the slice entry in `slices.md` and the test plan instead. The review and its fixes were committed as separate phases (`cc8b25e`, `e94a94d`, `e23f183`).

## Built
- `RunSnapshot(runId, requestId, definition, version, steps)` with `RunSnapshot.Step(stepId, status, attemptCount, lastWorkerId)`, sorted by `stepId`, unmodifiable.
- `Run.snapshot()`: plain values only; the ready set and unmet dependency counts are never stored (I-10, I-11).
- `Run.restore(RunSnapshot)`: rebuilds an equal run after checking the stored state could have been reached (exact step set, I-1 to I-6, worker exactly when there is an attempt, `failed` only with no attempts left, any step with an attempt only with every dependency `succeeded`, `blocked` only with a failed or blocked dependency, a definition present). Otherwise `IllegalArgumentException` naming the run.
- `RunRepository`: `exists`, `read(runId, mode, query)`, `update(runId, mode, change, afterSave)` and `LockMode { WAIT, SKIP }` replace `findById`, `findLock` and `save`. The store holds the run's lock for the whole call.
- `InMemoryRunRepository`: run and lock in one entry (as D-057); stores by reference, never snapshots. `findLock` stays public for tests only, not on the port.
- `RunService`: `changeRun` over `update` (log lines in `afterSave`, D-061) and `withRunLock` over `read`; no lock in the application layer any more.
- Endpoints: none added or changed.

## Tests added
- `RunRestoreTest`: T-113, T-114. `RunRandomizedTest`: T-113 (snapshot/restore after every operation).
- `SnapshotStoreTest` with the test-only `SnapshotRunRepository`: T-115 (`exerciseExample` success path, `exerciseFailureVariant`, 10 random seeds compared call by call).
- `InMemoryRunRepositoryTest`: T-116, T-48 update.
- 844 tests, all green (`JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`).

## Deviations from plan
- No plan existed (S-2 above). The review fixes did not change any decision: S-1 tightened `restore` to what D-072 already promised; N-1 and N-2 added notes to design §8.1 and the `update` Javadoc.

## Decisions made or changed
- D-072 (new, supersedes D-057).

## Next slice must know
- **Reach a run only through `RunRepository.read` / `update`.** There is no lock to take and no `save` to call. `change` runs under the lock; if it throws, nothing is saved and `afterSave` is not called. Put side effects that must follow the save in order (log lines, metrics) in `afterSave`.
- **`afterSave` runs before commit in a database adapter** (design §8.1): a failed commit leaves its effects behind for a change that was not stored. Keep `afterSave` to logging and metrics.
- **A new field on `Run` or a step must go into `RunSnapshot`, `snapshot()` and `restore`'s checks**, or it is silently lost on load. T-113 (round trip after every randomized operation) and T-115 (snapshot-only store vs in-memory) catch most omissions; extend T-114 for any new invariant.
- **A new invariant or state rule needs a matching check in `restore`.** The review's S-1 was exactly this: `restore` checked I-4 only for `in_progress` and `succeeded`, so a corrupt `failed` step loaded and later wedged an unrelated completion.
- **`restore` is O(steps + dependencies) per load.** The in-memory store never calls it; a database adapter pays it on every request.
- **An adapter must build the definition through `DefinitionValidator`**, not the `WorkflowDefinition` constructor (design §8.1).
- **`SnapshotRunRepository` is the template for a real adapter**: it finds the run by its row, keeps one lock per run, restores on every read and snapshots on every update.
- **Proof is by a test-only store, not a real database.** No adapter exists.

## Open issues
- None. Every review finding except S-2 was fixed; S-2 (skipped phases) was accepted by the human.
