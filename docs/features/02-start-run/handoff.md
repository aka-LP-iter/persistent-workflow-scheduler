# Handoff: 02-start-run (start run and run summary)

## Built
- Endpoints: `POST /workflows/{workflowName}/runs` (201 with `Location`, 200 for a repeat, 400, 404) and `GET /runs/{runId}` (200, 404).
- `domain/Run(runId, requestId, WorkflowDefinition definition)`: the aggregate. `status()` always returns `RUNNING` until slice 05. `summary()` returns an immutable `RunSummary`.
- `domain/StepState` (package-private): status, `attemptCount`, `lastWorkerId`. Getters only.
- `domain/StepStatus`, `domain/RunStatus`: all statuses from the state machine.
- `domain/IdRules`: the blank check and the 128 limit. `checkRequestId(requestId)` is public.
- `domain/RunRepository`: `createIfAbsent(workflowName, requestId, Supplier<Run>)` and `findById(runId)`. Implemented by `persistence/InMemoryRunRepository`.
- `application/RunService`: `startRun(workflowName, requestId)`, `getSummary(runId)`, and the private `withRunLock(runId, operation)`.
- `application/RunLocks` and `RunIdGenerator` (both package-private).
- `api/`: `RunController`, `StartRunRequest`, `StartRunResponse`, `RunSummaryResponse`, `StatusNames`.

## Tests added
All green, 243 tests in total:
- `RunIdSequenceTest`: T-30, T-38
- `RunApiTest`: T-30 to T-34, T-36, T-37
- `ConcurrentStartRunTest`: T-35
- `RunTest`: T-36
- `IdRulesTest`: T-33
- Supporting: `RunServiceLockTest`, `StatusNamesTest`

## Deviations from plan
- None. All five review findings are fixed. The production changes were one message text and one comment.

## Decisions made or changed
- New and active: D-049 (start check order), D-050 (`Location` on a new run), D-051 (how a run is loaded, changed and saved), D-052 (`requestId` used exactly as sent).
- Superseded: none.

## Next slice must know
- **Changing a run.** `withRunLock` does not save. Add `RunRepository.save` and one method on top of `withRunLock` that also saves. Claim must use that one, and so must complete in slice 04 (D-051). In memory, no test notices a forgotten save.
- **`Run.version`** does not exist yet. Slice 03 adds it, and its plan must say when the version goes up, because no doc does.
- **Unknown runs.** `withRunLock` already throws `RUN_NOT_FOUND`, and `RunLocks.find` never creates a lock. No test guards the second part yet: T-48 must check it.
- **`workerId` check.** Add it to `IdRules` next to `checkRequestId`, and reuse `ID_TOO_LONG`. Add `WORKER_ID_REQUIRED` and `INVALID_MAX_COUNT` to `ErrorCode` and to the status table in `GlobalErrorHandler`.
- **Check order for a claim.** Spec §2.3 lists the errors but not which one wins for an unknown run with bad input. Completion has an order (D-017) and so does start (D-049). Settle this before planning.
- **Request records** for run endpoints need `@JsonIgnoreProperties(ignoreUnknown = true)` (D-038).
- **Statuses in JSON.** Use `StatusNames.of(...)`, because `domain` has no JSON annotations.
- **Run ids in tests.** Only `RunIdSequenceTest` expects exact ids over HTTP, and it pays for a new context per test. In other API tests, use your own workflow name and read the `runId` from the response.
- **Concurrency tests.** `ConcurrentStartRunTest` builds the service without Spring, so 50 rounds are cheap. `RunServiceLockTest` shows how to check that an operation waits for the run lock.
- **`createIfAbsent` callback.** Keep it short, and never take a run lock or call the repository inside it.

## Open issues
- None new. The deferred items for slice 06 are unchanged and already tracked as GitHub issues.
