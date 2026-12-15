# State machine

## 1. Step statuses
| Status | Meaning | Terminal? |
|---|---|---|
| `pending` | Waiting. Runnable if all dependencies have `succeeded`. | No |
| `in_progress` | Claimed by a worker. One attempt is running. | No |
| `succeeded` | Finished successfully. | Yes |
| `failed` | Failed on its last allowed attempt. | Yes |
| `blocked` | Can never run because a dependency `failed` or is `blocked`. | Yes |

## 2. Step transitions
| ID | From | To | Trigger | Guard | Effects |
|---|---|---|---|---|---|
| T1 | `pending` | `in_progress` | claim | all dependencies `succeeded`; selected within `maxCount` by priority desc, stepId asc | `attemptCount += 1`; `lastWorkerId = workerId`; claim returns `attemptNumber = attemptCount`; step leaves the ready set |
| T2 | `in_progress` | `succeeded` | complete `success` | `workerId` and `attemptNumber` match | each dependent's `unmetDependencies -= 1`; a dependent that reaches 0 joins the ready set (D-054) |
| T3 | `in_progress` | `pending` | complete `fail` | match, and `attemptCount < maxAttempts` | step is claimable again at once (D-010): it rejoins the ready set |
| T4 | `in_progress` | `failed` | complete `fail` | match, and `attemptCount == maxAttempts` | run T5 for all dependents |
| T5 | `pending` | `blocked` | a dependency moved to `failed` or `blocked` | — | repeat T5 for this step's dependents (transitive, same operation); ready set unchanged, because a blocked step was never in it |

No other transition exists. Any completion attempted outside T2 to T4 is rejected (see spec §2.4). Terminal statuses never change.

When a run starts, every step is `pending` with `unmetDependencies` = its number of distinct dependencies, and the steps with 0 form the ready set (D-054).

Why an `in_progress` step can never be blocked: it was claimed only after all its dependencies `succeeded`, and `succeeded` is terminal. So T5 only ever applies to `pending` steps.

```
              claim (T1)
   ┌──────────┐ ─────────▶ ┌─────────────┐  success (T2)   ┌───────────┐
   │ pending  │            │ in_progress │ ──────────────▶ │ succeeded │
   └──────────┘ ◀───────── └─────────────┘                 └───────────┘
        │       fail, retries left (T3)  │
        │                                │ fail, no retries left (T4)
        │ dependency failed/blocked (T5) ▼
        ▼                          ┌──────────┐
   ┌──────────┐ ◀── propagates ─── │  failed  │
   │ blocked  │                    └──────────┘
   └──────────┘
```

## 3. Run status (derived, never stored) (D-004)
Computed from step statuses on every read:
1. All steps `succeeded` → `succeeded`.
2. Else, no step is `pending` or `in_progress` (so all are terminal) and at least one is `failed` or `blocked` → `failed`.
3. Else → `running`.

Consequences:
- After a step fails, independent branches keep running and the run stays `running` until they finish.
- Because blocking is applied eagerly (T5), any `pending` step can still run eventually. So rule 2 is the same as "nothing can progress".

## 4. Invariants
These must hold after every operation. Tests should assert them.
- I-1: `0 <= attemptCount <= maxAttempts`.
- I-2: `in_progress` ⇒ `attemptCount >= 1` and `lastWorkerId != null`.
- I-3: `pending` ⇒ `attemptCount < maxAttempts`.
- I-4: `in_progress` or `succeeded` ⇒ every dependency is `succeeded`.
- I-5: If any dependency of a step is `failed` or `blocked`, the step is `blocked`. (It cannot be `succeeded`, `in_progress` or `failed`, because it could never have been claimed.)
- I-6: `blocked` ⇒ `attemptCount == 0`.
- I-7: A step is `in_progress` for at most one worker and one attempt at a time.
- I-8: Run status matches §3 at every read.
- I-9: The step set and the definition snapshot of a run never change after the run starts.
- I-10: A step is in its run's ready set ⇔ it is `pending` and `unmetDependencies == 0` (D-054). So the ready set holds exactly the runnable steps.
- I-11: `unmetDependencies` = the number of the step's distinct dependencies that are not `succeeded`.
- I-12: Whenever no run lock is held, a run is in `ReadyRuns` ⇔ its ready set is not empty (D-055).

## 5. Atomicity (D-003)
Every operation that changes a run runs under that run's lock: load → domain method → save. The domain method either applies all its changes or throws before applying any. So a claim of N steps, or a failure plus its blocking cascade, is never seen half-done. The counters and the ready set are part of the run, so they change in the same all-or-nothing step. The run's place in `ReadyRuns` is set before its lock is released (design §4).

## 6. Worked example (failure variant from spec §6)
| After | load-model | validate-schema | write-audit | persist-metadata | publish-event | run |
|---|---|---|---|---|---|---|
| start | pending | pending | pending | pending | pending | running |
| claim A | in_progress(1) | pending | pending | pending | pending | running |
| load-model ok | succeeded | pending | pending | pending | pending | running |
| claim A ×2 | succeeded | in_progress(1) | in_progress(1) | pending | pending | running |
| write-audit ok | succeeded | in_progress(1) | succeeded | pending | pending | running |
| validate fail #1 | succeeded | pending(1) | succeeded | pending | pending | running |
| claim B | succeeded | in_progress(2) | succeeded | pending | pending | running |
| validate fail #2 | succeeded | failed(2) | succeeded | blocked | blocked | failed |
