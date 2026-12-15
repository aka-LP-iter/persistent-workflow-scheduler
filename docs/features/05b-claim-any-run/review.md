---
slice: 05b-claim-any-run
phase: review
branch: slice-05b-claim-any-run
reviewed_range: main..d11d19b
date: 2026-12-15
---

# Review: Claim from any run

Independent review of `git diff main...HEAD` (commits `f806da0` to `d11d19b`) against `docs/assessment.md`, the slice entry in `docs/slices.md`, `plan.md`, spec §1, §2.3, §2.8, R-3, R-8, NFR-2, NFR-22, NFR-23, state-machine §4 and §5, design §1 to §5, and decisions D-038, D-039, D-045, D-051, D-054, D-056, D-058, D-063 to D-065.

## Verdict
**No must-fix items.** Two should-fix items (one doc wording gap, one missing API-level check) and five nits. The code matches the approved plan with no deviations, and nothing contradicts the assessment.

## Test run
- `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`: **528 tests, 0 failures, 0 errors, 0 skipped** (38 test classes).
- `./mvnw test -Dtest=ConcurrentDispatchTest` run 3 times in a row: green each time. `mixedClaimsAreSafe` is itself a `@RepeatedTest(10)`.

## Must fix
None.

## Should fix

### S-1: NFR-22 and NFR-23 say less than the code does about busy runs
- Code: a run that is busy when the runs are listed is left out for the whole claim (`RunService.java:67`, `DispatchService.java:48`). A run that is busy at its pass-1 `tryClaim` is dropped from later passes of that claim (`DispatchService.java:56-64`). This is the design, and D-058's trade-off says it ("a run busy with another operation is skipped for that claim").
- NFR-22 (`spec.md:222`) excepts only "no other claim is running at the same time". But a completion or a `GET /runs/{runId}` that holds the only ready run's lock at listing time also makes a claim from any run return `[]` while work exists. No claim overlaps, so neither NFR-22's exception nor D-065 covers it.
- NFR-23 (`spec.md:223`) excepts a waiting run that is "busy with another operation at that moment". With `maxCount` ≥ 2, a run that was busy only at listing time stays out of the claim after it is free again, and another ready run can get several turns in the same claim. "At that moment" reads as the moment of each turn, not the moment of listing.
- Why it matters: reviewers score state transitions and edge cases; a stated guarantee that the code can break in a plain, non-overlapping case is the kind of gap they look for. T-97 is single-threaded, so it cannot catch this.
- Suggested fix (docs only, no code change): reword both NFRs so the exception is "a run that another operation holds when the claim lists runs or tries it is skipped for the rest of that claim". Per AGENTS.md this needs a decision entry (a new one that names spec.md NFR-22 and NFR-23, test-plan T-97, tradeoffs.md), since D-058 and D-065 must not be edited.

### S-2: T-96 (A) does not check the check order at the API level
- Test plan T-96 is level A and says "same codes as T-46 and T-47". T-47 includes "blank `workerId` with `maxCount` 0 → 400 `WORKER_ID_REQUIRED`" (D-059 order).
- `DispatchApiTest.java:69-99` checks each code alone, but not the combined case. It is checked only at unit level (`DispatchServiceTest.java:141-152`).
- Suggested fix: one MockMvc case, `{"workerId": " ", "maxCount": 0}` → `400 WORKER_ID_REQUIRED`.

## Nits

- **N-1** `src/test/java/com/kjhaveri/scheduler/api/RunIdSequenceTest.java:20` says it is "the only API test that expects exact run ids". `DispatchApiTest` now does too (`DispatchApiTest.java:22-26`). Already noted in `progress.md`.
- **N-2** `docs/design.md:60` still describes `withRunLock(runId, fn)` as "look up the lock (none → `404 RUN_NOT_FOUND`)". Under the skip mode added by D-063 an unknown run gives an empty result (`RunService.java:173-178`). Line 62 adds the mode but line 60 now reads as true for both modes. Add "(wait mode)" or fold the two lines together.
- **N-3** `DispatchService.java:56`: `List<ClaimedStep> step` is a list named in the singular. `claimedNow` or `oneStep` would read better next to `claimed`.
- **N-4** The human's ruling that the assessment's claim-order rule is per run is recorded only in `research.md:88-89`. That was a deliberate choice (no behaviour change, no decision entry), but it is the one place in this slice where the assessment was read narrowly. Suggest naming it in `handoff.md` and later in the README's assumptions (slice 07), so a reader of `decisions.md` and `tradeoffs.md` finds it.
- **N-5** For `/close-slice`: `STATUS.md` codebase map, test list and endpoint list need `DispatchService`, `DispatchedStep`, `DispatchController`, `DispatchedStepResponse`, `RunRepository.runIds()`, the new test classes and `POST /claims` (plan Phase 4 success criteria).

## Checklist

### Test-plan rows
| ID | Level | Test | Checks the outcome? |
|---|---|---|---|
| T-54 | U | `ArchitectureTest` `T54_run_and_workflow_never_call_dispatch`, now by class reference | Yes |
| T-91 | U+A | `DispatchServiceTest.runsTakeTurns:47`, `DispatchApiTest.runsTakeTurns:32` (strict JSON) | Yes: exact order, `runId`, `attemptNumber` |
| T-92 | U | `DispatchServiceTest.bigRunDoesNotHoldUpSmallRun:60` | Yes |
| T-93 | U | `leastRecentlyServedFirst:70` (Z, X, Y, Z, X, Y), `tieBySmallerRunId:84`, `tieByRunIdAsText:93` (`run-10` before `run-2`, D-064) | Yes |
| T-94 | C | `ConcurrentDispatchTest.busyAtListing:52`, `drainedBetweenListedAndClaimed:67`, `busyBetweenListedAndClaimed:77`; Run part in `RunServiceTryClaimTest:57-83` | Yes: timeouts, the step comes from the next run, the busy run is unchanged |
| T-95 | A | `DispatchApiTest.noRuns:49`, `nothingRunnable:57`; also U in `DispatchServiceTest:107-123` | Yes |
| T-96 | A | `DispatchApiTest:69-121`; U in `DispatchServiceTest:125-152` | Yes, except the combined order case at A (S-2) |
| T-97 | U | `DispatchServiceTest.randomizedTurnOrder:169`, 200 fixed seeds, seed in every message | Yes: NFR-22 and NFR-23 oracle after every claim, and every run finishes |
| T-98 | C | `ConcurrentDispatchTest.mixedClaimsAreSafe:101`, 8 threads, start gate, ×10 | Yes: no `(runId, stepId, attemptNumber)` twice; every run finished with no `pending` or `in_progress` step |

### Behaviour against spec and state machine
- §2.8 request, response shape and codes match: `DispatchController.java:21-26`, `DispatchedStepResponse.java`. Never `404`: an unknown run in `tryClaim` gives `[]` (`RunService.java:98-101`, tested at `RunServiceTryClaimTest.java:113`); a body `runId` is ignored (`ClaimRequest.java`, `DispatchApiTest.java:101-121`).
- Check order `workerId` then `maxCount`, before any lock, as §2.3 without the run check (`DispatchService.java:45-46`). A rejected claim calls no `tryClaim` (`DispatchServiceTest.java:151`).
- R-8 turn order: `TURN_ORDER` (`DispatchService.java:25-26`), `lastServed` read once per run before sorting (`:70-76`). R-3 within a run comes from the unchanged `Run.claim`.
- Passes stop when `maxCount` is reached or a pass claims nothing (`DispatchService.java:50-65`, tested at `DispatchServiceTest.java:154-167`, including which runs are tried).
- Each claimed step changes as in §2.3 (same `Run.claim`, same log lines through `claimLogLines`, `RunService.java:103-108`); checked at `DispatchApiTest.java:123-136` and `RunServiceTryClaimTest.java:85-100`.

### Assessment (D-053)
- No contradiction. The assessment's operations are unchanged; `POST /claims` is an addition, listed in `tradeoffs.md`. The claim-order question was ruled on by the human (per run, `research.md:89`); see N-4.

### Invariants I-1 to I-9 (and I-10)
- No domain code changed except the `RunRepository.runIds()` port. Every step change still goes through `Run.claim`, so its guards and the all-or-nothing rule (state-machine §5) apply unchanged. `tryClaim` asks for one step at a time and only after the input checks passed, so `Run.claim` cannot throw on input.

### Concurrency (D-003)
- Every run change goes through `changeRun`, still the only caller of `repository.save` (`RunService.java:153-163`); both lock modes release in `finally` (`:186-191`).
- `DispatchService` holds no run lock across calls and writes `lastServed` only after `tryClaim` returns (`DispatchService.java:56-59`), as design §4 and D-065 say.
- The skip mode never waits (`RunService.java:183`), so one claim from any run holds at most one lock and cannot deadlock.

### Design rules (AGENTS.md)
- No Spring in `domain` (only `java.util.List` added to `RunRepository`). Controller has no logic. Dispatch → Run only (D-056, enforced by T-54 and the existing store rules). No new interface or factory; `LockMode` is a private enum, not an abstraction layer.
- Names follow the glossary (claim, ready run, run, worker). Tests read as specifications and carry test IDs in display names.

## Fixes after review
Fixed at the human's request on 2026-12-15, before `/close-slice`. `./mvnw test`: 529 tests, 0 failures.
- **S-1 fixed (docs only):** new decision D-066. NFR-22 and NFR-23 now judge the busy-run exception when the claim lists the runs or tries a run, and say such a run is left out for the rest of that claim and goes first in the next. Affected docs updated in the same commit: spec.md NFR-22 and NFR-23, design.md §4 and §5, test-plan.md T-97, tradeoffs.md. No code change.
- **S-2 fixed:** `DispatchApiTest.workerIdCheckedBeforeMaxCount`, T-96 (A): `{"workerId": " ", "maxCount": 0}` → `400 WORKER_ID_REQUIRED`.
- Nits N-1 to N-5 are left for `/close-slice` or later slices.
