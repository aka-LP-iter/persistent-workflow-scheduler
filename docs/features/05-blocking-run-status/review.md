---
slice: 05-blocking-run-status
phase: review
branch: slice-05-blocking-run-status
reviewed_commit: ed713d1
date: 2026-12-15
---

# Review: 05-blocking-run-status (blocking propagation and run status)

Independent review of `git diff main...HEAD` (10 commits, `f857843`..`ed713d1`) against `docs/assessment.md`, spec R-2 and R-7 and NFR-14, state-machine §2 (T5), §3, §4 and §5, design §5 and §7, decisions D-004, D-007, D-016, D-054, D-060, D-061, D-062, and the plan (`plan.md`, approved).

## Verdict
**No must-fix items.** T5, the derived run status and the blocked-step log lines match the assessment, the spec and the state machine. Slice 04's review S-2 (issue #13, the late success into a blocked diamond step) is fixed and tested in both directions. One should-fix item: the all-or-nothing promise of state-machine §5 still depends on "impossible" guards that throw after the step has already changed. The rest are nits.

## Test run
- `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`: **479 tests, 0 failures, 0 errors, 0 skipped** (446 at the end of slice 04).
- `-Dtest='ConcurrentCompleteTest,ConcurrentClaimTest,ConcurrentStartRunTest'` run 3 times in a row: green each time.

## What was checked
- **Assessment (D-053).** "If any dependency becomes failed or blocked, dependent steps should become blocked", "blocked status should propagate transitively": `Run.blockDependents` (`src/main/java/com/kjhaveri/scheduler/domain/Run.java:189-207`) walks the reverse dependency map breadth first from the failed step and blocks every `pending` dependent in the same `complete` call. Run status is one of `running`, `succeeded`, `failed` (`Run.java:163-173`). No contradiction found.
- **State machine.** T5 is `pending → blocked` only (`StepState.java:89-92`, guarded by `requireStatus(PENDING)`), with `attemptCount` and `lastWorkerId` untouched (I-6). Run status follows §3 exactly: any `pending` or `in_progress` → `running`; else all `succeeded` → `succeeded`; else `failed`. It has no field behind it (D-004). `version` still goes up once per call, T5 included (`Run.java:133`, tested at `RunBlockingTest.java:45`, D-060).
- **Invariants.** `ReadinessOracle.assertInvariants` now checks I-5 and I-8 as well (`src/test/java/com/kjhaveri/scheduler/domain/ReadinessOracle.java:56-71`), and every new domain test calls it after every operation. I-11 holds for blocked steps: `dependencySucceeded()` now lowers the count on a `blocked` step (`StepState.java:100-110`), and T2 adds a dependent to the ready set only if it is `pending` (`Run.java:122`), so I-10 holds too. I-9 is untouched. I-1 to I-4 and I-7 cannot be reached by T5, which changes only `pending` steps.
- **Concurrency (D-003, D-061).** T5 runs inside `Run.complete`, which `RunService.complete` calls through `changeRun` under the run lock. The blocked-step lines are written under the same lock, right after the failure line (`RunService.java:92-101`; `RunServiceLogTest.java:93-106` asserts both order and `heldLock`).
- **Design rules.** No Spring in `domain`. No controller change. `CompletionResponse.from` ignores `blockedStepIds`, so the response body is unchanged (D-023). No new abstraction.
- **Docs.** D-062 is a new entry, and every doc under its **Affects** (spec NFR-14, design §7, test-plan T-81, tradeoffs) is updated in the same commit (`4c1f47c`).

## Test-plan coverage
| Test ID | Test(s) | Checks the outcome? |
|---|---|---|
| T-80 | `RunBlockingTest.directDependentsBlocked` | Yes: b, c `blocked`, `blockedStepIds` `[b, c]` |
| T-81 | `RunBlockingTest.transitiveDependentsBlockedInOneCall`, `dependentReachedTwiceBlockedOnce`; `RunServiceLogTest.blockedStepsLoggedAfterFailure` | Yes: all blocked in one call, `version + 1`, exact log lines (see N-1) |
| T-82 | `RunBlockingTest.diamondLateSuccessAfterBlock`, `diamondMirrorLateSuccessAfterBlock`; `StepStateTest.dependencySucceededOnBlockedStep` | Yes: c succeeds, d stays `blocked`, count 2 → 1, run `failed` |
| T-83 | `RunBlockingTest.independentBranchContinues` | Yes: x then y claimable, `running` until y finishes |
| T-84 | `RunStatusTest.allSucceededChain`, `singleStepSucceeds`; `RunApiTest.succeededRun` | Yes |
| T-85 | `RunStatusTest.singleStepFails`, `RunBlockingTest.failedAndBlockedRunIsFailed`; `RunApiTest.failedRun` | Yes, the API test compares the whole summary strictly |
| T-86 | `RunStatusTest.independentBranchKeepsRunRunning` | Yes |
| T-87 | `ClaimApiTest.claimOnSucceededRun`, `claimOnFailedRun` | Yes, strict `[]` (see N-2) |
| T-88 | `RunBlockingTest.blockedStepsNeverClaimed`, `secondFinalFailureBlocksNothingNew`, `completeBlockedStepRejected`; `StepStateTest.block`, `blockNotPendingThrows`; `RunServiceLogTest.secondFailureLogsOnlyItsOwnLine` | Yes |
| T-89 | `RunApiTest.repeatedStartAfterSuccess`, `repeatedStartAfterFailure` | Yes: 200, same `runId`, final status |
| T-90 | `RunBlockingTest.readySetHoldsNoBlockedStep`, `allTerminalMixHasNothingRunnable`, `allSucceededHasNothingRunnable`; I-10 in every oracle call | Yes (see N-3) |
| T-62, T-63 (changed) | `RunCompleteTest.failOnLastAttemptFails`, `failWithOneAttemptFailsAtOnce` | Yes, now expect `blocked` / `failed` |

Every row for this slice has at least one test that checks the expected state, not only that nothing is thrown.

## Must fix
None.

## Should fix

### S-1. A broken guard during T2 or T5 leaves a half-applied change in the stored run
- `src/main/java/com/kjhaveri/scheduler/domain/Run.java:130-131`: T4 calls `state.fail()` and only then `blockDependents`, which can throw: the D-054 ready-set assertion (`Run.java:199-201`) and `block()`'s `PENDING` guard (`Run.java:202`, `StepState.java:90`).
- `Run.java:118-122`: likewise, T2 calls `state.succeed()` before `dependencySucceeded()`, which can still throw for an `in_progress` dependent or a count of 0 (`StepState.java:101-108`).
- `InMemoryRunRepository` stores runs by reference (`src/main/java/com/kjhaveri/scheduler/persistence/InMemoryRunRepository.java:44-51`), so if one of these throws, the step is already `failed` (or `succeeded`) and some dependents may be `blocked`, with no `version++`, no log line, and a 500 to the client. That breaks state-machine §5 ("either applies all its changes or throws before applying any") and could break I-5.
- All of these paths are impossible if the state machine is right, which is why they are assertions, so this is not a bug today. But slice 04's S-2 showed exactly this kind of "impossible" guard becoming reachable one slice later. And the code claims all-or-nothing in its javadoc (`Run.java:92-96`).
- **Status: fixed after review** (`slice-05: fix review S-1`, tested by `RunCompleteAtomicityTest`). Line numbers above are from `ed713d1`.
- Fix (small, domain only): in the T4 branch, run the walk read-only first (collect the ids to block and run the ready-set and status checks), then call `state.fail()` and `block()` on the collected steps. Alternatively, record in the handoff that §5 holds only for the D-017 checks, not for internal assertions, and add a sentence to state-machine §5. Either way it is the human's call; the first keeps the existing promise true.

## Nits

### N-1. T-81 log test uses a three-step chain; the test-plan row says four
- `docs/test-plan.md:97` says "Chain a→b→c→d" for both the state and the log lines. `src/test/java/com/kjhaveri/scheduler/application/RunServiceLogTest.java:39-42` registers `a→b→c`. It proves the same rule, but the test does not match the row it names. Either add `d` or say "chain" in the row without a length.

### N-2. T-87's failed run has no blocked step
- `src/test/java/com/kjhaveri/scheduler/api/ClaimApiTest.java:179-187` uses a single-step workflow, so the "failed" run is all `failed`, never `failed` plus `blocked`. The domain test `RunBlockingTest.allTerminalMixHasNothingRunnable` covers the mix, so this is only about the API level: an `a→b` workflow here would make T-87 also prove that a run with blocked steps returns `[]` through HTTP.

### N-3. The D-054 ready-set assertion in T5 has no direct test
- `Run.java:199-201` cannot be reached through the public API, which is right for an assertion. I-10 in the oracle already proves that no blocked step is ever in the ready set (T-90). Leaving it untested is fine; mentioning it here so the handoff can say it is deliberate.

### N-4. `CompletionOutcome.blockedStepIds` is a domain field kept only for logging
- `src/main/java/com/kjhaveri/scheduler/domain/CompletionOutcome.java:8-15`. The javadoc says so, and the plan chose it. It is the simplest way to get T5 lines without the service re-diffing state, and it also fits a future audit table (D-062 "In production"). No change suggested; worth one line in the handoff, because slice 05b and 06 (metrics `scheduler.steps.blocked`, NFR-16) can reuse it.

### N-5. `ReadinessOracle.runStatusOf` mirrors the production rule
- `src/test/java/com/kjhaveri/scheduler/domain/ReadinessOracle.java:76-84`. It is written differently (streams, "can progress") from `Run.status()`, which is good, but both read the same three-line rule. The hand-written expectations in `RunStatusTest` and `RunBlockingTest` are what really pin the behaviour down, and they do. No change needed.

## For `/close-slice`
- Close GitHub issue #13 (slice 04 review S-2): fixed by `StepState.dependencySucceeded()` accepting `blocked` (`StepState.java:100-110`) and T2's `pending` check (`Run.java:122`), tested by both T-82 diamond tests.
- STATUS.md "Known gaps" can drop the "main is not a finished run lifecycle" warning: runs now finish as `succeeded` or `failed`.
