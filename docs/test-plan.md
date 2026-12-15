# Test plan

Every row needs at least one test whose display name starts with the test ID, e.g. `@DisplayName("T-41 claim orders by priority desc then stepId asc")`.
Level: **U** = domain unit test (no Spring), **A** = API test (MockMvc), **C** = concurrency test (real threads), **E** = end-to-end through the API.

## Slice 0: Walking skeleton
| ID | Level | Case | Expected |
|---|---|---|---|
| T-01 | U | ArchUnit: `domain` imports nothing outside `java.*`; `api` does not access `persistence` | rule passes |
| T-02 | A | `GET /actuator/health` | 200, status UP |
| T-03 | A | Malformed JSON body to any POST endpoint | 400 `MALFORMED_REQUEST`, standard error body |
| T-04 | A | Unknown path, wrong method, unsupported content type, unexpected exception (D-069) | 404 / 405 (+`Allow`) / 415 / 500 with codes `ENDPOINT_NOT_FOUND` / `METHOD_NOT_ALLOWED` / `UNSUPPORTED_MEDIA_TYPE` / `INTERNAL_ERROR`, standard error body, no leaked exception message. Other Spring 4xx errors are rethrown: under MockMvc they keep their status; through the container `/error` answers them (T-112) |

## Slice 1: Register workflow definition (spec §2.1, §2.7, §4.1)
| ID | Level | Case | Expected |
|---|---|---|---|
| T-08 | A | `Accept` that excludes JSON, or is not a media type: valid definition; invalid definition; unknown workflow; unknown path | 201; 400; 404; 404, all with the normal JSON body (D-047) |
| T-09 | U | ArchUnit: only `DefinitionValidator` calls the constructors of `WorkflowDefinition` and `StepDefinition` (D-042) | rule passes |
| T-10 | A | Valid definition (the spec §6 example) | 201, stored definition returned, `Location: /workflows/model-publish` (D-033) |
| T-11 | U | `workflowName` missing; blank `"  "` | `WORKFLOW_NAME_REQUIRED` |
| T-12 | U | `steps` missing; `[]` | `EMPTY_STEPS` (D-009) |
| T-13 | U | `stepId` missing; blank; `null` element in `steps` | `STEP_ID_REQUIRED`; the `null` element also gets `PRIORITY_REQUIRED` and `INVALID_MAX_ATTEMPTS` (D-031) |
| T-14 | U | Two steps with the same `stepId`; the same plus a cycle | `DUPLICATE_STEP_ID` on the second occurrence only (D-046); no `DEPENDENCY_CYCLE` (D-031) |
| T-15 | U | `maxAttempts` 0; -1; missing | `INVALID_MAX_ATTEMPTS` |
| T-16 | U+A | `priority` missing; `null` | `PRIORITY_REQUIRED` in `details`, 400 `INVALID_WORKFLOW_DEFINITION`, nothing stored (D-029) |
| T-17 | U | Dependency on a step not in the definition; `null` or blank entry; the same unknown entry twice; on a step whose id has a bad character | `UNKNOWN_DEPENDENCY`; the repeated entry is reported once (D-031); the badly named step gives no `UNKNOWN_DEPENDENCY` (D-046) |
| T-18 | U | Step depends on itself | `SELF_DEPENDENCY` only, not also `DEPENDENCY_CYCLE` |
| T-19 | U | Cycles: a↔b; a→b→c→a; a cycle not reachable from any root | `DEPENDENCY_CYCLE` |
| T-20 | U+A | Definition with three different problems | all three in `details`, in request order with indexed `field` paths (D-031, D-046), 400 `INVALID_WORKFLOW_DEFINITION` |
| T-21 | U | Step lists the same dependency twice | accepted; stored once, in order of first occurrence (D-014, D-034) |
| T-22 | U | Negative priority | accepted (D-013) |
| T-23 | U | 1,001 steps; 1,001 distinct dependencies on one step; 129-char id or name; a very long `stepId` with several problems; a limit exceeded plus another problem; 1,001 entries with 1,000 or fewer distinct; more than 100 problems | `LIMIT_EXCEEDED`, one per violation (D-039); no message repeats the long `stepId` (D-046); the other problem is reported too; no `LIMIT_EXCEEDED` for the 1,001 entries (D-031); exactly 100 details and the total in `message` (D-040) |
| T-24 | A | Register the same name twice; an invalid definition whose name is taken | second gets 409 `WORKFLOW_ALREADY_EXISTS` (D-005); 400 `INVALID_WORKFLOW_DEFINITION` |
| T-25 | C | 20 threads `POST /workflows` with the same name at once | exactly one 201, the rest 409 |
| T-26 | U | Diamond a→b, a→c, b→d, c→d | valid (no false cycle) |
| T-27 | U | In `workflowName` or `stepId`: `/`, `\`, a leading or trailing space, a tab, an accented letter, exactly `.` or `..`; a blank value; `my workflow`, `v1.2` and all allowed characters | `INVALID_CHARACTER`; blank gets only its `..._REQUIRED` code; accepted unchanged (D-037) |
| T-28 | A | `priority` or `maxAttempts` as `"10"`, `1.5`, a blank string; `stepId` as `123`, `1.5`, `true`; a dependency as `123`; an unknown field at the top level; a misspelled `dependecies` in a step; a repeated `steps` or `dependencies` | 400 `MALFORMED_REQUEST`, nothing stored (D-030, D-038, D-048) |
| T-29 | A | `GET /workflows/{workflowName}`: registered; registered as `my workflow`, using the returned `Location`; unknown | 200, same body as the 201, for both; 404 `WORKFLOW_NOT_FOUND` (D-033, D-037) |

## Slice 2: Start run and run summary (spec §2.2, §2.5)
| ID | Level | Case | Expected |
|---|---|---|---|
| T-30 | A | Start a run; the same with `workflowName` also in the body, as in the exercise's example (D-038) | 201, `run-1`, `running`, `Location: /runs/run-1` (D-050); accepted |
| T-31 | A | Same workflow + same `requestId` again | 200, same `runId` (D-006), no `Location` (D-050) |
| T-32 | A | Same `requestId`, different workflow; same workflow, `requestId` with a leading space; same workflow, `requestId` in another case (D-052) | new run for all three |
| T-33 | A | Blank or missing `requestId`; 129 characters | 400 `REQUEST_ID_REQUIRED`; 400 `ID_TOO_LONG` (D-045) |
| T-34 | A | Unknown workflow; the same with a blank `requestId` | 404 `WORKFLOW_NOT_FOUND` for both (D-049) |
| T-35 | C | 20 threads start the same `(workflow, requestId)` at once | one run created; all return its id (NFR-3) |
| T-36 | U+A | Summary of a new run | all steps `pending`, `attemptCount` 0, `lastWorkerId` null, sorted by `stepId` |
| T-37 | A | Summary of unknown run | 404 `RUN_NOT_FOUND` |
| T-38 | A | Three different starts | ids `run-1`, `run-2`, `run-3` (D-015) |

## Slice 3: Claim (spec §2.3, R-1, R-3, R-5, R-6)
| ID | Level | Case | Expected |
|---|---|---|---|
| T-40 | U | First claim on a new run | only steps with no dependencies |
| T-41 | U | Mixed priorities and equal priorities | priority desc, then stepId asc |
| T-42 | U | `maxCount` smaller than runnable; larger than runnable, including 500 (D-039); nothing runnable while running | truncated; fewer returned; `[]` |
| T-43 | U | Claimed step | `in_progress`, `attemptCount` 1, `lastWorkerId` set, `attemptNumber` 1 |
| T-44 | U | Claim again while steps are `in_progress` | `in_progress` steps not returned |
| T-45 | U | Step whose dependency is not yet `succeeded` | not returned |
| T-46 | A | `maxCount` missing; 0; -1 | 400 `INVALID_MAX_COUNT` (D-039) |
| T-47 | A | Blank `workerId`; 129 characters; blank `workerId` with `maxCount` 0 | 400 `WORKER_ID_REQUIRED`; 400 `ID_TOO_LONG` (D-045); 400 `WORKER_ID_REQUIRED` (D-059) |
| T-48 | U+A | Unknown run; unknown run with a blank `workerId` and `maxCount` 0 | 404 `RUN_NOT_FOUND`, and no lock or entry is created (D-057, D-072); still 404 `RUN_NOT_FOUND` (D-059) |
| T-49 | C | 50 threads claim on one run with many runnable steps | no step returned twice; total claimed = runnable count (NFR-1) |
| T-50 | U | stepIds `a10`, `a2`, `B` at equal priority | lexicographic `String.compareTo` order: `B`, `a10`, `a2` |
| T-51 | A | The exercise's example claim body, with `runId` in it (D-038) | 200, same result as without it |
| T-52 | U | New run; a step that lists the same dependency twice | ready set holds exactly the steps with no dependencies; the repeated dependency counts once, `unmetDependencies` 1 (D-014, D-054) |
| T-53 | U | Claims until nothing is runnable | each claim takes its steps out of the ready set; I-10 and I-11 hold after every claim; `hasRunnableSteps()` is false at the end |
| T-54 | U | ArchUnit: only `WorkflowService` uses `WorkflowDefinitionRepository`, only `RunService` uses `RunRepository`, and `RunService` and `WorkflowService` never depend on `DispatchService` (D-056) | rule passes |

## Slice 4: Complete step attempt and retries (spec §2.4, R-4)
| ID | Level | Case | Expected |
|---|---|---|---|
| T-60 | U | `success` | step `succeeded`; its dependents become runnable |
| T-61 | U | `fail` with attempts left, then claim by another worker | step `pending`; next claim gives `attemptNumber` 2 and updates `lastWorkerId` (D-010, D-012) |
| T-62 | U | `fail` on the last attempt | step `failed` |
| T-63 | U | `maxAttempts` 1 and `fail` | `failed` at once |
| T-64 | U+A | Complete a `pending` step; a `succeeded` step; the same completion twice | 409 `STEP_NOT_IN_PROGRESS` (D-019) |
| T-65 | U+A | Wrong `workerId` | 409 `WORKER_MISMATCH` |
| T-66 | U+A | Old `attemptNumber` after a retry was claimed (fencing) | 409 `ATTEMPT_MISMATCH` |
| T-67 | A | `result` = `"done"` | 400 `INVALID_RESULT` |
| T-68 | A | `attemptNumber` missing; 0 | 400 `INVALID_ATTEMPT_NUMBER` |
| T-69 | A | Unknown `stepId` | 404 `STEP_NOT_FOUND` |
| T-70 | A | Check order: unknown run + bad input → 404 `RUN_NOT_FOUND`; bad input + unknown step → 400; not in progress + wrong worker → `STEP_NOT_IN_PROGRESS`; wrong worker + wrong attempt → `WORKER_MISMATCH` | first failing check wins (D-017) |
| T-71 | A | Response body | `{runId, stepId, stepStatus, attemptCount, runStatus}` (D-023) |
| T-72 | C | Threads claiming and completing on the same run at once | invariants I-1 to I-7 hold; no lost updates |
| T-73 | A | The exercise's example completion body, with `runId` and `stepId` in it; `workerId` of 129 characters | 200, same result as without them (D-038); 400 `ID_TOO_LONG` (D-045) |
| T-74 | U | Step d depends on b and c; b succeeds, then c succeeds | after b, d is not runnable (`unmetDependencies` 1); after c, d is runnable (D-054) |
| T-75 | U | `fail` with attempts left on a priority-9 step while a priority-5 step is runnable | the step is back in the ready set and is claimed before the priority-5 step |
| T-76 | U | A claim of two steps, a failed completion, then a claim of the retry by another worker; and a rejected completion | one `step_transition` line per transition, each written while the run lock is held, in the order the changes were applied; none for the rejected completion (NFR-14, D-061) |

## Slice 5: Blocking and run status (R-2, R-7, state-machine §3)
| ID | Level | Case | Expected |
|---|---|---|---|
| T-80 | U | Step fails for good | direct `pending` dependents `blocked` |
| T-81 | U | Chain a→b→c→d, a fails | b, c, d all `blocked` in one operation (D-016); log lines `a in_progress→failed`, then one `pending→blocked` line per blocked step in walk order, with empty `workerId` and `attemptNumber` 0 (D-062) |
| T-82 | U | Diamond, b fails, c still running | d `blocked`; c continues normally |
| T-83 | U | Two independent branches, one fails | other branch still claimable; run stays `running` |
| T-84 | U+A | All steps succeed | run `succeeded` |
| T-85 | U+A | Failure and nothing left pending or in progress | run `failed` |
| T-86 | U | Step failed but another step is `in_progress` | run `running` |
| T-87 | A | Claim on a `succeeded` run; on a `failed` run | 200 `[]` (D-007) |
| T-88 | U | Blocked steps | `attemptCount` 0, never claimable, never change |
| T-89 | A | Idempotent start repeated after the run finished | 200, existing run with its final status |
| T-90 | U | A step fails for good with `pending` dependents; a run whose steps are all terminal | no blocked step is ever in the ready set; the finished run's ready set is empty (D-054) |

## Slice 5b: Claim from any run (spec §2.8, R-8, NFR-22, NFR-23, D-058)
| ID | Level | Case | Expected |
|---|---|---|---|
| T-91 | U+A | Two ready runs with 3 runnable steps each; one claim from any run with `maxCount` 4 | steps alternate run-1, run-2, run-1, run-2; each run's steps in claim order; each item carries its `runId` |
| T-92 | U | Run A with 100 runnable steps, run B with 1; claims from any run with `maxCount` 1 | B's step is taken by the second claim (NFR-23) |
| T-93 | U | Three ready runs: one never served, two served at different times; claims from any run with `maxCount` 1, repeated | the never-served run first, then the least recently served; ties by `runId` as text, so `run-10` before `run-2` (R-8, D-064) |
| T-94 | C | One run's lock held by another thread; another run drained between being listed and being claimed | both are passed over without waiting, and the claim takes from the next run (NFR-2) |
| T-95 | A | No run has a runnable step; no runs at all | 200 `[]` |
| T-96 | A | Blank `workerId`; 129 characters; `maxCount` missing, 0, -1; a body with a `runId` | same codes as T-46 and T-47; the `runId` is ignored (D-038) |
| T-97 | U | Randomized, one thread: several runs, random claims from any run and completions | whenever some run has a runnable step, a claim from any run returns at least one step (NFR-22); while a ready run waits, no other run gets two turns (NFR-23). One thread, because the guarantee is for claims that do not overlap (D-065) and no run is ever busy, so the busy-run exception (D-066) never applies |
| T-98 | C | Threads mixing claims from any run, claims within one run and completions across several runs | no step claimed twice; workers that loop until nothing is left finish every run. Turn order is not checked, because claims overlap (D-065) |

## Slice 6: Acceptance and hardening
| ID | Level | Case | Expected |
|---|---|---|---|
| T-100 | E | Spec §6 steps 1–7 exactly as written, with the exercise's request bodies unchanged (D-038) | exact outputs |
| T-101 | E | Spec §6 continuation 8–11 | run `succeeded` |
| T-102 | E | Spec §6 failure variant | validate-schema `failed`, persist-metadata and publish-event `blocked`, run `failed` |
| T-103 | C | Stress: several runs, many worker threads claiming (within one run and from any run) and completing at random | every attempt completed at most once; invariants hold at the end; all runs reach a terminal status |
| T-104 | U | Randomized: random valid DAGs and random results, check invariants I-1 to I-11 after every operation, and compare the ready set with the full scan (steps that are `pending` with all dependencies `succeeded`) | all hold; the ready set always equals the scan (D-054) |
| T-105 | A | Body over 1 MB, with and without `Content-Length`, on every body endpoint, through MockMvc and the real container; exactly 1 MB (D-067) | `400 BODY_TOO_LARGE`, standard body, nothing stored; exactly 1,048,576 bytes accepted |
| T-106 | U | Captured logs for one claim and one completion; a `workerId` with a line break | one `step_transition` line each with all fields (NFR-14); still one line (D-045) |
| T-107 | U | 1,000-step workflow: claim, complete, summary timings; a claim from any run with 1,000 ready runs | p99 under 50 ms (NFR-9), lenient threshold to avoid flakiness |
| T-108 | A | (optional) Metrics after a claim and a completion; a rejected completion; `GET /actuator/metrics` (D-071) | counters increased (NFR-16); a rejected change counts nothing; `/actuator/metrics` is 404 |
| T-109 | U | Line coverage of the `domain` package, measured by the build during `./mvnw test` (GitHub issue #6) | at least 90% (NFR-19); below it the build fails |
| T-110 | A | An unexpected exception; a request to an unknown path of several thousand characters; an unknown method such as `FOO%` (GitHub issue #3, D-068) | the `event=unexpected_error` line carries the request method and path, control characters escaped (D-045); the `ENDPOINT_NOT_FOUND` and `METHOD_NOT_ALLOWED` messages are fixed and never echo the path or method |
| T-111 | A | Through the real servlet container, not MockMvc: `GET /workflows/a%2Fb`, `a%5Cb`, `a%00b`, a request line over 8 KB, an unknown HTTP version (505), an unknown `Transfer-Encoding` (501) (GitHub issue #5, D-070) | the standard body: `400 REQUEST_REJECTED` for each, never a 500; the valve maps 404 → `ENDPOINT_NOT_FOUND` and other 5xx → `INTERNAL_ERROR` |
| T-112 | A | Every Spring MVC exception the finished API can raise without an `ErrorCode`; `/error` called directly and forwarded with each status; a multipart body through the container (GitHub issue #2) | none returns Spring's default body: each is mapped to the standard body as in D-069 or listed there as unreachable (NFR-11); a multipart body gets `415 UNSUPPORTED_MEDIA_TYPE` |

## Slice 7: README
No tests. Checklist in `docs/slices.md`.

## Slice 8: Run restore and store-owned locking (D-072)
| ID | Level | Case | Expected |
|---|---|---|---|
| T-113 | U | `Run.snapshot()` then `Run.restore` on a new run, a run mid-way (succeeded, retried, in progress), a failed run with blocked steps, and after every operation of the T-104 randomized runs | equal snapshot, summary, ready set, unmet counts and `version`; invariants hold; a restored run then claims and completes exactly like the original; a snapshot does not change with the run and its steps are unmodifiable |
| T-114 | U | `Run.restore` of stored state that could not have been reached: a step missing, unknown or repeated; no status; each of I-1 to I-6 broken; a worker without an attempt or the reverse; `failed` with attempts left; `failed`, or `pending` after a retry, with a dependency not `succeeded`; `blocked` with no failed or blocked dependency; negative `version`; blank `runId` or `requestId`; no definition | `IllegalArgumentException` naming the run; nothing built |
| T-115 | U | `RunService` over a test-only store that keeps only snapshots and restores the run on every call: the exercise's example and failure variant; 10 random seeds compared call by call with the in-memory store | same claims, outcomes, rejections, summaries and ready runs |
| T-116 | U | `InMemoryRunRepository.read` and `update`: an unknown run; the lock during the work and `afterSave`; a change that throws; a run another thread holds, under skip | empty and nothing created; held during both, released after; nothing saved, no `afterSave`, lock released; empty at once and unchanged |
