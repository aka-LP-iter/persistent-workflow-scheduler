# Trade-offs and production path

One row for every **active** decision: what it gives up, and how it scales or what replaces it in production. `decisions.md` holds the reasoning. Update this file in the same commit as any decision. Slice 07 builds the README's trade-offs and assumptions from it.

Last checked against the original exercise (`assessment.md`): 2026-12-15.

## Beyond the exercise
Places where we are stricter than the exercise, add to it, or settle something it leaves open. Each one belongs in the README as an assumption.

| Topic | Exercise | Ours | Decision |
|---|---|---|---|
| Empty `steps` | Not mentioned | Rejected. Such a run would count as `succeeded` at once | D-009 |
| Missing `priority` | Listed as a step field, no rule for leaving it out | Rejected | D-029 |
| Names and step ids | Invalid only if missing, blank or duplicated | Also limited to ASCII letters, digits, `.`, `-`, `_` and inner spaces | D-037 |
| Sizes | No limits | 1,000 steps, 1,000 dependencies per step, 128 characters, 1 MB body | D-039, D-045 |
| Unknown or repeated fields, and wrong JSON types | Not mentioned | Wrong types and repeated fields rejected everywhere, unknown fields only when registering | D-030, D-038, D-048 |
| Registering a name twice | Not mentioned | Rejected with 409 | D-005, D-043 |
| When a run is `failed` | Not defined | Only when nothing can progress any more | D-004 |
| "Runnable again later" | No delay defined; the example claims it on the next call | Claimable at once | D-010 |
| `requestId` scope | "Idempotent by requestId", then "same workflowName and requestId" | The pair is the key | D-006 |
| `requestId` matching | Not defined | Compared exactly as sent: never trimmed, upper and lower case differ | D-052 |
| Reading a definition | Not asked for | `GET /workflows/{workflowName}` | D-033 |
| Claiming from any run | Claim takes a `runId` | `POST /claims` added next to the required claim within one run; the least recently served ready run goes first | D-058 |
| Claim order across runs | "Higher priority first, then smaller stepId"; every claim names a run | The rule applies within one run. `POST /claims` takes turns between runs, so it can return a lower-priority step from one run before a higher-priority step from another | D-058, slice 05b ruling (issue #16) |

## Architecture and storage
| Decision | Trade-off | In production |
|---|---|---|
| D-001 Java, Spring Boot, HTTP | Heavier than a library or console app | Instances become stateless once state moves to a database |
| D-002 In-memory storage behind ports | State is lost on restart, one instance only, runs are never removed | PostgreSQL adapters behind the same ports. Archive finished runs |
| D-003 One lock per run | Works in one process only. Operations on one run wait for each other | Row lock on the run (design §8.1) |
| D-015 `run-N` ids | Ids repeat after a restart and across instances. Easy to guess | Database sequence, or UUIDv7 |
| D-020 Ids in the URL | Differs from the exercise's example bodies. D-038 keeps those working | Add a version prefix such as `/v1` before the first outside client |
| D-022 No authentication | Anyone can call it, and `workerId` is trusted | Gateway with OAuth or mTLS. Take the worker from its identity |
| D-056 Each platform owns its data | A read across platforms goes through the owner's service, which can cost more than reading the data directly. The packages don't show the platforms | Each platform can become its own service and database; Run publishes events instead of others reading its tables |
| D-072 Store runs work under the run's lock; runs saved as snapshots | `RunService` cannot hold a lock itself. Restoring checks every step on each load. Proved by a snapshot-only test store, not a real database | `read`/`update` become transactions with `SELECT … FOR UPDATE` (or `SKIP LOCKED`), `Run.restore` on load, `Run.snapshot` on save |
| D-051 Only the change method saves a run | A change that skips it is never saved, and in memory no test notices | Reads are plain queries, only changes write |
| D-063 Run store lists its ids; run lock waited for or skipped | Listing grows with every run ever started, finished ones included. The lock methods carry a mode most callers set to wait | `ready_step` partial index instead of listing; `FOR UPDATE SKIP LOCKED` and `FOR UPDATE` (design §8.1) |
| D-060 `version` bumped once per change, inside `Run` | Each new changing method must remember to bump it, checked by a test per method. Nothing reads it in memory | `UPDATE … WHERE version = ?` with the loaded version, or unused under the row lock (design §8.1) |
| D-053 The assessment outranks our docs | Rules it fixes, such as claim order and claims per run, can't be changed for throughput | Product requirements or an API contract owned outside the team |

## Definitions and validation
| Decision | Trade-off | In production |
|---|---|---|
| D-005, D-043 Definitions can't be updated | A fix needs a new name | Versioning, designed in design §8.5 |
| D-009 Empty workflow rejected | Can't register a placeholder | No change needed |
| D-013 Any integer priority | Teams can outbid each other with ever larger numbers | Agree on named levels that map to integers |
| D-014 Duplicate dependencies merged | Hides a harmless client mistake | No change needed |
| D-024, D-033 Full definition returned, and a GET | Large bodies for large workflows. More API to support | Allow caching, since a definition never changes |
| D-029 Priority required | More to type for simple workflows | No change needed |
| D-030 No type conversion | Clients that send `"10"` must fix their code | No change needed |
| D-031 One detail per violation | More validator logic than stopping at the first error | No change needed |
| D-034, D-042 Drafts, and only the validator builds definitions | Two extra record types. Checked by a test, not the compiler | The database adapter becomes a second allowed caller |
| D-037 Allowed characters | Accented letters and other symbols are rejected | Add a separate display name if needed |
| D-038 Unknown fields rejected only when registering | A mismatched id in a run request body is ignored | Deploy servers before clients when adding definition fields |
| D-048 Repeated fields rejected | The parser tracks field names, a small cost per request | No change needed |
| D-039 Size limits, no maximum for `maxCount` or `maxAttempts` | One worker can take every runnable step. A high `maxAttempts` can repeat a failing step for long | Configurable claim cap per worker, and retry backoff |
| D-040 At most 100 details | Very broken requests need several rounds | No change needed |
| D-046 Messages don't repeat client values | Less specific messages, so clients must read `field` | No change needed. A UI can highlight fields from the paths |

## Running steps
| Decision | Trade-off | In production |
|---|---|---|
| D-004 Run fails only when nothing can progress | Clients hear about a lost run later than at the first failure | Store the status in the same transaction so it can be searched. Alert on the first failed step |
| D-006 Key is `(workflowName, requestId)` | Reusing a `requestId` on another workflow is not flagged. Keys are kept forever | Unique constraint. Expire old keys with archived runs |
| D-052 `requestId` used exactly as sent | A stray space on a retry starts a second run | No change needed |
| D-049 Unknown workflow reported before a bad `requestId` | One problem per request, and it reveals whether a workflow exists | Check authorization first |
| D-050 `Location` on a new run | One more part of the response to keep stable | Include any version prefix in the header |
| D-059 Claim checks the run before its input | One problem per request, and it reveals whether a run exists | Check authorization first |
| D-007 Finished run gives `[]` | Looks the same as "nothing ready yet", so workers must check the summary | Return the run status with the claim, or push work through a queue |
| D-010 Immediate retry | A struggling dependency is hit again at once | Backoff with jitter, stored as a next-eligible time per step |
| D-054 Readiness tracked as it changes | Counters and the ready set must stay in step with statuses; a missed update leaves a step stuck or runs it early. A success costs O(d log n) instead of O(1). Guarded by I-10, I-11 and a test that compares with a full scan | `unmet_dependencies` column updated in the same transaction, and a partial index on ready steps (design §8.1) |
| D-058 Claim from any run, least recently served first | Each claim looks at every run, finished ones included. A busy run is skipped for that claim. Turns ignore run size and priority. Workers still poll when nothing is ready | `ready_step` index plus Dispatch's own `run_turn` table, with `FOR UPDATE SKIP LOCKED` (design §8.1); long polling (§8.6); weighted turns if some runs matter more |
| D-064 Turn ties compare `runId` as text | Among never-served runs, `run-10` goes before `run-2`, not in start order | Tie-break by whatever the `run_turn` index gives cheaply; fairness does not depend on it |
| D-066 A run skipped as busy misses the rest of that claim | For one claim with a large `maxCount`, a run busy for a moment can watch another run take several turns; it goes first in the next claim | `FOR UPDATE SKIP LOCKED` skips a locked row for that query only, the same rule (design §8.1) |
| D-065 Turn order exact only for claims that don't overlap | Under heavy concurrent polling, turns are approximately fair. Each step is still claimed once | `run_turn` rows taken with `FOR UPDATE SKIP LOCKED`, so overlapping claims pick different runs (design §8.1) |
| D-011 `attemptCount` counts claims | A crashed worker uses up an attempt | Matches lease expiry counting as a failed attempt |
| D-012 Only the last worker is kept | No history of earlier attempts | `step_attempt` table (design §8.3) |
| D-016 Blocking applied at once | The failing completion does the whole cascade inside the lock | Same transaction, with one batch update |
| D-017 Fixed check order | One problem per request, and it reveals whether a run exists | Check authorization first |
| D-018 No timeouts or leases | If a worker disappears, its step and run never finish | Leases and timeouts (design §8.2, §8.4) |
| D-019 Repeated completion is a 409 | After a lost reply, a worker can't tell "already recorded" from "rejected" | Accept an identical repeat with 200 |
| D-023 Completion returns the new state | More response fields to keep stable | No change needed |
| D-045 Long ids rejected, log values escaped | One more error code | Structured JSON logs |
| D-061 Log lines written under the run lock | The run lock is held a little longer while the line is written; only that run waits | Audit history in a `step_attempt` table or event log in the same transaction (design §8.3); async appender for operator logs |
| D-062 Blocked-step log line describes the blocked step | A reader looks one line up for the failure that caused the block | A `caused_by_step_id` column in the audit table (design §8.3) |
| D-071 Counters recorded after a change, not exposed over HTTP | Counters readable in-process only. Every hand-built `RunService` needs a `MeterRegistry` | Prometheus registry behind the management port |

## Errors
| Decision | Trade-off | In production |
|---|---|---|
| D-008 One error body, specific codes | More codes to document and keep stable | Publish them in an OpenAPI document |
| D-069 `/error` answers with the standard body; unreachable Spring errors listed | Through the container an unexpected Spring 4xx (413, 431) becomes a plain 400. A new bound parameter or validation annotation must re-check D-069's list | The gateway answers most malformed requests first; codes published in OpenAPI |
| D-070 Container rejections get the standard body | One Tomcat-specific valve; a container switch means redoing it. The status-to-code rule lives in two places | A gateway normalises or rejects such URLs first |
| D-067 Body limit checked while reading, `400 BODY_TOO_LARGE` | 400, not HTTP's 413. A body over 2 MB may see the connection closed before the 400 is read | The gateway enforces the size first |
| D-068 Messages never echo the path or method | No hint in the response of which path or method was wrong | Structured logs and a request id tie the response to the log line |
| D-047 Always JSON, `Accept` ignored | A client that accepts only another format gets JSON, not a 406 | No change needed until a second format is added |
| D-028, D-041 Separate code enums | Three enums instead of one | The domain works behind other transports unchanged |
