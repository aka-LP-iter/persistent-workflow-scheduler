---
slice: 03-claim
phase: review
branch: slice-03-claim
reviewed_commits: 1d79c88..5345049
date: 2026-12-15
---

# Review: 03-claim (claim runnable steps within one run)

## Verdict
**No must-fix items.** The slice does what `docs/assessment.md`, spec §2.3, state-machine T1 and the plan say. Every test-plan row T-40 to T-54 has a test that checks the real outcome. The suite is green. There is one should-fix item, a comment in `TransitionLog` that claims more than the code does, and a few nits.

## Test run
- `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`: **340 tests, 0 failures, 0 errors, BUILD SUCCESS**.
- `ConcurrentClaimTest` (T-49) run 3 more times on its own: 20/20 repetitions green each time.
- Environment note: on this Mac, `./mvnw test` without `JAVA_HOME` stops with "Unable to locate a Java Runtime". This is the machine, not the code. NFR-21 assumes JDK 21 is installed.

## Assessment check (D-053)
Nothing contradicts the assessment.
- "return up to maxCount steps that are ready to run": `Run.java:61` loops while `claimed.size() < maxCount` and the ready set is not empty.
- "claiming a step should mark it as in_progress": `StepState.java:43`.
- "include the attemptNumber for each claimed step": `ClaimedStep`, `ClaimedStepResponse.java:6`, response shape checked strictly in `ClaimApiTest.java:41-44`.
- Claim order "higher priority first, lexicographically smaller stepId second": `ClaimOrder.java:18-19`.
- "maxCount must be greater than 0" and "blank workerId" invalid: `Run.java:44-48`, `IdRules.java:23-31`.
- "step claiming should behave atomically": all of `Run.claim` runs inside `changeRun` under the run lock (`RunService.java:66`, `80-97`).
- The exercise's example claim body, with `runId` in it, works (T-51, `ClaimApiTest.java:137-153`).

## Behaviour against spec and state machine
- **T1 effects** (state-machine §2): `PENDING` → `IN_PROGRESS`, `attemptCount += 1`, `lastWorkerId = workerId`, returns the new count (`StepState.java:39-47`); the step leaves the ready set by `pollFirst` (`Run.java:62`). Matches D-011 and D-012.
- **Start state** (state-machine §2, D-054): `unmetDependencies` = number of distinct dependencies, the zero ones go in the ready set (`Run.java:33-40`).
- **Check order** (spec §2.3, D-059): run exists (`RunService.java:60-62`) → `workerId` blank → too long (`RunService.java:63`) → `maxCount` (`RunService.java:64`), all before the lock is taken. A body that cannot be parsed is `MALFORMED_REQUEST` first, through the existing handler.
- **HTTP status**: `WORKER_ID_REQUIRED` and `INVALID_MAX_COUNT` → 400 (`GlobalErrorHandler.java:40-41`), `RUN_NOT_FOUND` → 404, success 200 with a JSON array, possibly `[]`.
- **D-038**: `ClaimRequest` ignores unknown fields (`ClaimRequest.java:10`); the URL decides the run.
- **D-030**: `maxCount` as a string is `MALFORMED_REQUEST` (`ClaimApiTest.java:155-163`); `null` or missing `maxCount` reaches the service as `null` → `INVALID_MAX_COUNT` (`ClaimRequest.java:11`, `Integer`).
- **D-060**: `version` goes up once per call that claimed something (`Run.java:66-68`), tested both ways (`RunClaimTest.java:149-171`).
- **D-051**: `changeRun` is the only path that saves (`RunService.java:80-86`); one save per claim, none when rejected (`RunServiceClaimTest.java:80-98`).
- **D-057**: lock and run are created together inside `computeIfAbsent` before the key is published (`InMemoryRunRepository.java:26-31`); `findLock` never creates anything (`InMemoryRunRepository.java:41-43`); `RunLocks` is gone.
- **NFR-14**: one `step_transition` line per claimed step (`RunService.java:68-71`), with the six fields in design §7's order (`TransitionLogTest.java:12-20`), passed as an argument so a value is never a format string.

## Invariants
- I-1, I-3: only `PENDING` steps are in the ready set, and a new run's steps have `attemptCount` 0, so a claim makes it at most 1 ≤ `maxAttempts`. The oracle asserts I-1 and I-3 after every claim (`ReadinessOracle.java:43`, `50`).
- I-2, I-7: `StepState.claim` sets the worker and count together; one `StepState` holds one worker and one attempt.
- I-4: a step only enters the ready set with `unmetDependencies == 0`; nothing lowers the count in this slice.
- I-5, I-6: no blocking yet; nothing new can break them.
- I-8: `status()` is still always `RUNNING`, as planned for slice 05.
- I-9: the step map and snapshot are `final` and never replaced.
- I-10, I-11: checked by `ReadinessOracle.assertInvariants` after every claim in T-53 (`RunClaimTest.java:124-147`), against a full scan written without `ClaimOrder` (`ReadinessOracle.java:28-29`).

## Concurrency (D-003)
Every change to a run goes through `changeRun` → `withRunLock` (lock → load → change → save → unlock in `finally`, `RunService.java:80-97`). Summary reads take the lock too. Runs are never removed, so the early `findLock` check and the later lookup in `withRunLock` cannot disagree. T-49 (`ConcurrentClaimTest.java:47-78`) uses a `CountDownLatch` start gate, 50 threads, 200 steps, and checks no duplicates, the total, and that every step ended `in_progress` with `attemptCount` 1.

## Design rules (AGENTS.md)
- No Spring in `domain`; ArchUnit T-01 still passes.
- No logic in `RunController.claim` (`RunController.java:36-41`): it maps the request and response only.
- T-54's three rules (`ArchitectureTest.java:53-77`) match D-056. Test classes are not imported (`ImportOption.DoNotIncludeTests`), so the test double in `RunServiceClaimTest` does not trip the rule.
- No needless abstractions: `ClaimOrder` is a single comparator, `TransitionLog` is a package-private pure function, `checkMaxCount` lives on `Run` with no class of its own.
- Names follow the glossary: ready set, `unmetDependencies`, claim, attempt.

## Test-plan coverage
| Test ID | Test | Checks the real outcome? |
|---|---|---|
| T-40 | `RunClaimTest.java:19-25` | yes, exact step ids |
| T-41 | `ClaimOrderTest.java:13-19`, `RunClaimTest.java:27-33` | yes, exact order with negative, equal and mixed priorities |
| T-42 | `RunClaimTest.java:35-59` | yes: truncation, 4 and 500, `[]` while in progress |
| T-43 | `RunClaimTest.java:61-72` | yes, summary row and `attemptNumber` |
| T-44 | `RunClaimTest.java:74-82` | yes |
| T-45 | `RunClaimTest.java:84-91` | yes |
| T-46 | `ClaimApiTest.java:58-77` (A); `RunClaimTest.java:191-211`, `RunServiceClaimTest.java:74-78` supporting | yes, code and message |
| T-47 | `ClaimApiTest.java:79-119` (A); `IdRulesTest`, `RunClaimTest.java:173-201` supporting | yes, including the D-059 case and 128 accepted |
| T-48 | `InMemoryRunRepositoryTest.java:23-31`, `RunServiceClaimTest.java:47-60` (U); `ClaimApiTest.java:121-135` (A) | yes, including that no lock or entry is created |
| T-49 | `ConcurrentClaimTest.java:47-78` | yes |
| T-50 | `ClaimOrderTest.java:21-27`, `RunClaimTest.java:93-99` | yes |
| T-51 | `ClaimApiTest.java:137-153` | yes, compared strictly with a run claimed without `runId` |
| T-52 | `RunClaimTest.java:101-122` | yes |
| T-53 | `RunClaimTest.java:124-147` | yes, oracle and invariants after every claim |
| T-54 | `ArchitectureTest.java:53-77` | yes |

## Findings

### Must fix
None.

### Should fix
1. **`TransitionLog` says a value cannot fake another field, but it can.** `TransitionLog.java:8-9` says client values are escaped so that "a value cannot fake another field or line". `escape` (`TransitionLog.java:28-46`) only handles `\`, line breaks and other control characters. It does not touch spaces or `=`. A `workerId` of `w from=failed` gives `… workerId=w from=failed attemptNumber=1 from=pending to=in_progress`, so a key-value parser sees an extra, false `from` field. The test name at `TransitionLogTest.java:33` ("so an escaped value cannot be faked") repeats the claim. D-045 only promises that line breaks and control characters are escaped, so the code meets the spec; the comment does not. Two ways to fix it:
   - correct the comment and the test name to say that only line breaks and other control characters are escaped, so that one transition is always one line (matches D-045 as written), or
   - quote client values, or escape spaces and `=` too, and add a decision entry, because that changes the log format in design §7.

   The first is the small fix. The second is the safe one if T-106 in slice 06 is meant to parse these lines.

### Nits
1. **Log lines can come out of order once completions exist.** `RunService.java:67-71` logs after the lock is released, as the plan says. With only T1 that is harmless. In slice 04, a completion that fails (T3, `in_progress` → `pending`) and an immediate re-claim of the same step by another thread can log in the opposite order. `attemptNumber` tells them apart, but an audit reader (design §8.3) would see the sequence reversed. Worth a sentence in design §7 or a decision in slice 04.
2. **`Run.claim` relies on I-10 for all-or-nothing.** If a non-`PENDING` step were ever in the ready set, `StepState.claim` would throw in the middle of the loop (`Run.java:61-65`), after earlier steps were already claimed and polled. Only a bug can cause this, and the oracle guards it. A one-line comment at the loop would make the dependency visible.
3. **`escape` misses Unicode line separators.** `Character.isISOControl` (`TransitionLog.java:37`) does not cover U+2028 and U+2029, which some log viewers show as line breaks. D-045 says "control characters", so this is within the spec.
4. **`rejectedClaimSavesNothing` does not check that the calls failed.** `RunServiceClaimTest.java:93-95` discards the result of `catchThrowableOfType`. The save count would still catch a wrong outcome for the first two calls, but asserting the codes would make the test read as a specification.
5. **T-52's repeated-dependency test checks only the counter.** `RunClaimTest.java:116-122` could also check that `b` is not in the ready set, to cover both halves of the row in one place.
6. **`progress.md` Phase 1 is not ticked.** "Committed: `<hash>`" is still open, though the commit exists (`1d79c88`). For `/close-slice` to tidy up.
