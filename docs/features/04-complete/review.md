---
slice: 04-complete
phase: review
branch: slice-04-complete
reviewed_commit: edf66a9
date: 2026-12-15
---

# Review: 04-complete (complete step attempt and retries)

Independent review of `git diff main...HEAD` (8 commits, `d964a24`..`edf66a9`) against `docs/assessment.md`, spec §2.4 and §4.2, R-4, NFR-14, state-machine T2 to T4 and §4 and §5, design §2, §4, §5, §7, and decisions D-010, D-017, D-019, D-023, D-038, D-045, D-051, D-054, D-059, D-060, D-061.

## Verdict
**No must-fix items.** The behaviour matches the spec, the state machine and the assessment for everything this slice owns. Three should-fix items: two are about recording the known slice 05 gaps so they are not lost, and one is test-plan traceability for D-061. The rest are nits.

## Test run
- `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`: **446 tests, 0 failures, 0 errors, 0 skipped** (was 340 at the end of slice 03).
- `-Dtest='ConcurrentCompleteTest,ConcurrentClaimTest'` run 3 times in a row: green each time (20 repetitions per class per run).

## Must fix
None.

## Should fix

### S-1. D-061 (log order under the lock) has no test-plan ID
- `src/test/java/com/kjhaveri/scheduler/application/RunServiceLogTest.java:49` tests the new NFR-14 rule ("in the order the changes were applied", `docs/spec.md:234`) but is named only after the decision. `docs/test-plan.md:128` (T-106) covers log content, not order or the lock.
- AGENTS.md: the test plan maps every rule to a test ID. As it stands, the new rule cannot be traced from the test plan.
- Fix: add a row (or widen T-106) for "lines of one run are written under its lock in the order applied", point `RunServiceLogTest` at it, and add `test-plan.md` to D-061's **Affects** (D-061 is new in this slice, so it can still be corrected before merge).

### S-2. The slice 05 cascade will trip the `dependencySucceeded` guard and break all-or-nothing
- `src/main/java/com/kjhaveri/scheduler/domain/StepState.java:91-92`: `dependencySucceeded()` requires `PENDING`.
- `src/main/java/com/kjhaveri/scheduler/domain/Run.java:113-119`: T2 calls `state.succeed()` first, then walks the dependents.
- Correct for this slice: no step can be `blocked` yet. But in slice 05, take `d` depending on `b` and `c`: `c` fails its last attempt (T4 + T5 makes `d` `blocked`), then `b`, already `in_progress`, succeeds. `dependencySucceeded()` on the blocked `d` throws `IllegalStateException` after `b` is already `succeeded`. The result is a half-applied change (state-machine §5) and a 500. I-11 also needs the count to go down for a blocked step.
- The plan mentions this ("slice 05 widens the guard to `BLOCKED`", plan.md Phase 2), but nothing outside the plan records it yet.
- Fix (at close, no code change now): list it in the handoff's "Open issues" and the slice 05 GitHub issue, with that exact scenario as a required test (diamond with one final failure and one late success).

### S-3. Make the I-5 gap explicit in the handoff and STATUS
- `src/main/java/com/kjhaveri/scheduler/domain/Run.java:124-127`: after T4, dependents stay `pending` with an unchanged `unmetDependencies`. Spec §2.4 ("all steps that depend on it ... become `blocked` at once") and the assessment rule "if any dependency becomes failed or blocked, dependent steps should become blocked" are not yet met. `src/test/java/com/kjhaveri/scheduler/domain/RunCompleteTest.java:73-76` (T-62) pins this down.
- This is in scope as defined (`docs/slices.md`, 04 "Not doing"), so it is **not** a contradiction of the assessment for the finished product. But once this slice merges, `main` has runs that never finish after a final failure with dependents: claims return `[]` forever and the status stays `running`.
- Fix (at close): say so plainly in the handoff's "Known gaps" and in STATUS.md, so that nobody tags or demos `main` between slices 04 and 05 thinking the run lifecycle is complete.

## Nits

- **N-1. The guard messages read worse than before.** `StepState.java:55,64,70,79,92` with `:100-102` produce "Only a PENDING step can claimed", "... can retried", "... can have a dependency succeed". On `main` the message was "Only a pending step can be claimed". Pass a full phrase (`"be claimed"`, `"be retried"`) and print the status in lower case.
- **N-2. Rejection tests that do not say which rejection they expect.** `RunServiceLogTest.java:71-75` swallows any `RuntimeException` (the comment says `WORKER_MISMATCH`, but nothing checks it). `RunServiceCompleteTest.java:100-104` ignores each `catchThrowableOfType` result. If one of the calls stopped throwing, the save count would still catch it, but the test reads better if each call asserts its code.
- **N-3. Unchecked setup steps.** `CompleteApiTest.java:63` assumes the claim returns `b` and does not assert it. `RunCompleteTest.java:140` (`futureAttempt`) does not assert that the setup claim returned attempt 2. Its sibling at `:131` does.
- **N-4. Invariant labels in the concurrency test.** `ConcurrentCompleteTest.java:160` labels the check "I-2/I-7", but a single summary cannot show I-7. The test really covers I-7 through `attemptCount == claims` at `:115-117`. Rename the label to "I-2" and say where I-7 is covered.
- **N-5. A D-030 case from the plan is missing.** The plan lists `"attemptNumber": 1.0` → `MALFORMED_REQUEST`. `CompleteApiTest` covers only `"1"` (`:184`). This is low risk, because D-030 is global and `StrictJsonTest.java:38` covers `1.0` for registration.

## Checklist

### Test-plan rows (T-60 to T-75)
| ID | Test(s) | Checks the outcome? |
|---|---|---|
| T-60 | `RunCompleteTest.java:22` | Yes: outcome, summary row, ready set `[c, b]`, a later claim, invariants |
| T-61 | `RunCompleteTest.java:40` | Yes: `pending`, ready, next claim is attempt 2 by `w2`, `lastWorkerId` |
| T-62 | `RunCompleteTest.java:59` | Yes: `failed` with 3 attempts, not ready, the dependent's state pinned |
| T-63 | `RunCompleteTest.java:80` | Yes |
| T-64 | U `RunCompleteTest.java:94,100,107`; A `CompleteApiTest.java:73,85` | Yes: code, plus "no change" (summary, ready set, counters, version) |
| T-65 | U `RunCompleteTest.java:114,120`; A `CompleteApiTest.java:97` | Yes, including exact-match cases |
| T-66 | U `RunCompleteTest.java:127,136`; A `CompleteApiTest.java:110` | Yes: same worker, so check 6 is really reached |
| T-67 | `CompleteApiTest.java:125,136`; `CompletionResultTest` | Yes |
| T-68 | `CompleteApiTest.java:157,168`; `RunCompleteTest.java:171` | Yes |
| T-69 | `CompleteApiTest.java:190`; `RunCompleteTest.java:145` | Yes |
| T-70 | `CompleteApiTest.java:202,210,220,230`; `RunServiceCompleteTest.java:44-87`; `RunCompleteTest.java:151-168` | Yes: all four pairs, and the order inside check 2 |
| T-71 | `CompleteApiTest.java:36,48,60` | Yes: `STRICT` body compare, exactly five fields |
| T-72 | `ConcurrentCompleteTest.java:67` | Yes: no rejections, invariants seen by an observer thread, `attemptCount == claims` (no lost update) |
| T-73 | `CompleteApiTest.java:240,262,278` | Yes: same body with and without the ids, the URL wins, `ID_TOO_LONG` |
| T-74 | `RunCompleteTest.java:183` | Yes: `unmetDependencies` 1 then 0, and the ready set |
| T-75 | `RunCompleteTest.java:201` | Yes |

### Behaviour against spec and state machine
- D-017 order: run exists (`RunService.java:79`) → `workerId` → attempt number → result (`:82-84`) → step exists → `in_progress` → worker → attempt (`Run.java:99-111`). Matches spec §2.4, with the input order as listed there.
- HTTP status: `GlobalErrorHandler.java` rows 400/400/404/409/409/409 match spec §4.2.
- T2 / T3 / T4 guards and effects match state-machine §2. T3 keeps `attemptCount` and `lastWorkerId` (`StepState.java:68-75`). T3 puts the step back in the ready set (D-010, D-054) (`Run.java:121-123`). T4 leaves the ready set alone.
- D-019: a repeated completion is `STEP_NOT_IN_PROGRESS` (tested in U and A).
- D-023 response shape: `CompletionResponse.java:6`.
- D-038: the URL's ids win (`RunController.java:44-48`, tested at `CompleteApiTest.java:262`).
- D-060: `version` goes up once per accepted completion, and not on a rejection (`Run.java:128`; `RunCompleteTest.java:215,265`).

### Assessment (D-053)
No contradiction. Only a claimed step can be completed. A fail with attempts left is runnable again. A fail with none left is `failed`. Every completion validation rule in the assessment has a code and a test. Blocking is deferred by the slice plan (S-3).

### Invariants
- I-1, I-3: `retry()` only with attempts left, and `fail()` only with none (`StepState.java:69-84`).
- I-2, I-7: T2 to T4 leave `in_progress`, and a step is claimed again only from `pending`.
- I-4: added to `ReadinessOracle` and asserted after every domain operation in `RunCompleteTest`.
- I-6, I-9: untouched.
- I-10, I-11: T2 decrements and adds at 0, T3 re-adds, T4 leaves the ready set. The oracle checks both after every domain operation.
- I-5, I-8: not yet true by design (slice 05). See S-2 and S-3.

### Concurrency (D-003, D-051, D-061)
- Every change goes through `changeRun` (`RunService.java:100-109`): lock → load → change → save → log → unlock. `complete` uses it (`:86`). The input checks run before the lock and touch no run state, as D-059 does.
- `RunServiceLogTest` proves the lines are written while the lock is held, and in order.
- A rejected change neither saves nor logs (`RunServiceCompleteTest.java:98`, `RunServiceLogTest.java:66`).

### AGENTS.md design rules
- No Spring in `domain`, and ArchUnit is green. The controller only maps (`RunController.java:44-49`). No new needless abstraction: `CompletionResult` and `CompletionOutcome` are a plain enum and a record. `RecordingRunRepository` is shared test code, not a production interface.
- Names follow the glossary (`attemptNumber`, `workerId`, `stepStatus`, `runStatus`, ready set, `unmetDependencies`). Test display names carry their test IDs.

## Fixes after review (2026-12-15)
The human chose to fix S-1 and all nits. S-2 and S-3 are left for `/close-slice` to record in the handoff and STATUS.md. Slice 05's T-82 ("diamond, b fails, c still running") is the natural place for the S-2 test, if it goes on to let `c` succeed.

| Finding | Fix |
|---|---|
| S-1 | `docs/test-plan.md` gains T-76 (log lines under the lock, in order, none for a rejection). `RunServiceLogTest` is named after T-76. D-061 **Affects** now lists `test-plan.md T-76`. `docs/slices.md` 04 tests are T-60 to T-76 |
| N-1 | `StepState` guard messages now read "A step must be pending to be claimed, this one is in_progress" (lower-case status names). `StepStateTest` pins two of them |
| N-2 | `RunServiceLogTest` and `RunServiceCompleteTest.rejectedCompletionSavesNothing` assert each rejection's `ErrorCode` |
| N-3 | `CompleteApiTest.finalFailResponse` asserts the claim returns `b`. `RunCompleteTest.futureAttempt` asserts the setup claim is attempt 2 |
| N-4 | `ConcurrentCompleteTest` labels the check "I-2", and its comment says I-7 is covered by `attemptCount == claims` |
| N-5 | `CompleteApiTest.attemptNumberAsDecimal`: `"attemptNumber": 1.0` → `400 MALFORMED_REQUEST` |

After the fixes, `./mvnw test` ran 447 tests with 0 failures. `ConcurrentCompleteTest` and `ConcurrentClaimTest` were green 3 runs in a row.
