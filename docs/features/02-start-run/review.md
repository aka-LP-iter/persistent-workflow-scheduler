---
slice: 02-start-run
phase: review
git_commit: 1aecc14
date: 2026-12-14
status: done
---

# Review: 02-start-run (start run and run summary)

**Result: no must-fix items. 2 should fix, 3 nits.** I found no bug in the production code. Both should-fix items are rules that the code follows but no test protects.

## Scope reviewed
- `git log --oneline main..HEAD`: 9 commits, from `fb5e6b6` to `1aecc14`.
- `git diff main...HEAD`: all production and test code, plus the doc changes.
- Checked against the spec, state-machine, design and decision sections that slices.md lists for this slice, the invariants (state-machine §4), T-30 to T-38, the approved plan, and the AGENTS.md rules.

## Test run
`JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`: **238 tests, 0 failures, 0 errors, BUILD SUCCESS.** `ConcurrentStartRunTest` then passed 3 times in a row.

Two extra checks, both in scratch copies outside the repo:
- **Probes with `curl`** on the running app: 22 requests, including a `null` body, an encoded workflow name, an XML `Accept` header and wrong methods. Every status and code matched the spec, and nothing was logged as an unexpected error.
- **17 deliberate bugs**, one at a time, with the full test suite run on each. 13 made a test fail. One (a lock that is never released) made the suite hang until my 2-minute limit. The other 3 left all tests green:
  - folding the case of `requestId`: finding 1
  - taking no run lock: finding 2
  - `RunLocks.find` creating a lock for an unknown run: already planned as T-48 in slice 03, so not a finding here

Line coverage of `domain` (NFR-19) was not measured.

## Findings

### Must fix
None.

### Should fix

**1. No test checks that upper and lower case `requestId`s are different requests.**
`src/test/java/com/kjhaveri/scheduler/api/RunApiTest.java:78-87`, `docs/test-plan.md` T-32
- D-052 says `requestId` is never trimmed, and that upper and lower case differ. Only the trimming half is tested.
- The code is correct: `"r1"` and `"R1"` start two runs. But lower-casing the key in `persistence/InMemoryRunRepository.java:23` left all 238 tests green.
- **Why it matters:** with that bug, a client would silently get another request's run back.
- **Suggested fix:** add `"R1"` to the T-32 test, and to the T-32 row in the test plan.

**2. No test checks that the summary and a repeated start take the run lock.**
`src/main/java/com/kjhaveri/scheduler/application/RunService.java:40`, `:45` and `:55-63`
- Both do take it, as D-003 and design §4 require. But removing `lock()` and `unlock()` left all 238 tests green.
- Nothing can go wrong yet, because a run never changes in this slice. From slice 03 on, a summary without the lock could show a half-applied claim.
- No later row in the test plan names this case. T-49 and T-72 cover claiming and completing, not reading.
- **Suggested fix:** in an `application` test, hold the run's lock, then check that `getSummary` and a repeated `startRun` wait until it is released. I tried both tests in the scratch copy: they pass on the current code and fail without the lock. Adding a test-plan row in slice 03 instead would also work.

### Nit

**3.** `api/GlobalErrorHandler.java:28-29`: the `MALFORMED_REQUEST` message says the body may have "unknown" fields. The start endpoint ignores unknown fields (D-038), so there the hint can mislead. The text is from slice 01, but this is the first endpoint where it doesn't fit.

**4.** `api/RunApiTest.java:115-122`: T-34 loops over three `requestId`s in one test, so a failure doesn't say which one broke. T-33 just above uses `@ParameterizedTest`, which does.

**5.** `persistence/InMemoryRunRepository.java:23-28`: `computeIfAbsent` can briefly make starts of unrelated runs wait for each other, when their keys share a map bin. The callback is short, so this is harmless. The plan's research notes it, but the code doesn't. A short comment would warn anyone who later adds slow work to the callback.

## Test-plan coverage
Every row has a test that checks the real outcome.

| Row | Test | Notes |
|---|---|---|
| T-30 | `RunIdSequenceTest.java:29-40`, `RunApiTest.java:40-50` | Strict body comparison and exact `Location`. Also covers a different `workflowName` in the body |
| T-31 | `RunApiTest.java:52-64` | Also checks that there is no `Location` |
| T-32 | `RunApiTest.java:66-87` | Both listed cases covered. Finding 1 goes beyond the row |
| T-33 | `RunApiTest.java:89-111`, `IdRulesTest.java:15-42` | Both sides of the limit. Blank wins over too long |
| T-34 | `RunApiTest.java:113-122` | Also covers a `requestId` that is too long |
| T-35 | `ConcurrentStartRunTest.java:41-54` | 50 rounds. Exactly one start is the creator, and the repeats use up no ids. Fails on a `get` followed by a `put`, and when the run is stored after its key |
| T-36 | `RunTest.java:14-21`, `RunApiTest.java:135-156` | Strict comparison, with an upper-case id to check the order |
| T-37 | `RunApiTest.java:158-166` | |
| T-38 | `RunIdSequenceTest.java:42-51` | Two workflows share one sequence |

## Checked, no problem found
- **Check order (D-049):** malformed body, then workflow, then blank, then length.
- **Idempotent start (NFR-3):** the order is id, lock, run stored, key published. A repeated start can't receive a `runId` that isn't ready. No thread holds the map and a run lock together, so they can't deadlock.
- **Run lock (D-003):** nothing changes a run after it is created. Every read of a stored run goes through `withRunLock`, which releases the lock in `finally`.
- **Invariants:** steps start `pending` with 0 attempts, which satisfies I-1 and I-3. I-2 and I-4 to I-7 can't be broken yet, because there are no transitions. I-8 holds, because a new run is always `running`. I-9 holds, because the definition is deeply immutable and the step map never changes after construction.
- **Encapsulation:** no `StepState` leaves `Run`, and a `RunSummary` is immutable.
- **Design rules:** no Spring in `domain`, no logic in the controller, and the only new interface is the `RunRepository` port. Names follow the glossary.
- **`IdRules` refactor:** `DefinitionValidatorTest` is unchanged and green. The limit and the blank check each have one home.
- **Docs:** D-049 to D-052 agree with the code and with the docs they affect.
- **Scope:** nothing from a later slice was built. `save`, `version` and the reverse dependency map are left to slices 03 and 05, as approved in the plan.
- **For `/close-slice`:** `docs/STATUS.md` still says the slice 01 pull request is open, as the research noted.
