# Build plan: slices

Each slice is a thin, end-to-end piece that ends with green tests and a commit tagged `slice-NN`. Work happens in `docs/features/<NN-name>/`. Do not start slice N+1 until slice N is closed.

Each slice lists the docs to read, so a fresh session reads only what it needs.

---

## 00-skeleton: Walking skeleton
- **Goal:** a buildable Spring Boot project with the agreed structure and guard rails, so later slices only add behaviour.
- **Delivers:** Maven wrapper project (Java 21, latest stable Spring Boot, pinned in STATUS.md), packages from AGENTS.md, `ErrorCode` + `DomainException` + `GlobalErrorHandler` with the standard error body, Actuator health, ArchUnit rules, JUnit 5 + AssertJ, `.gitignore` already present.
- **Read:** spec §2 (error body), §2.6, §4.2 (`MALFORMED_REQUEST`), NFR-11, NFR-17, NFR-21; design §1, §6.
- **Tests:** T-01 to T-04 (T-04 added by D-027, now superseded by D-069).
- **Not doing:** any workflow behaviour.
- **Check before starting:** `java -version` shows 21 or later on the Mac.

## 01-register: Register workflow definition
- **Delivers:** `StepDefinition`, `WorkflowDefinition` and their drafts, `CycleDetector`, `DefinitionValidator` (all rules, cycle detection, limits, all errors together), `WorkflowDefinitionRepository` + in-memory implementation, strict JSON types and fields (D-030, D-038, D-048), JSON-only responses (D-047), HTTP-level codes moved to `api/ApiErrorCode` (D-041), `POST /workflows`, `GET /workflows/{workflowName}`.
- **Read:** spec §1, §2.1, §2.7, §4.1, NFR-5 to NFR-8; design §2, §3, §5 (validation); decisions D-005, D-009, D-013, D-014, D-024, D-029 to D-031, D-033, D-034, D-037 to D-043, D-046 to D-048.
- **Tests:** T-08 to T-29.
- **Not doing:** runs.

## 02-start-run: Start run and run summary
- **Delivers:** `Run` aggregate (creation only), `StepState`, `RunStatus` derivation (simple version: returns `running` until slice 5 completes it), `RunRepository` + in-memory implementation with idempotency map, run id generator, `RunLocks`, `RunService.withRunLock` (used by the summary), `POST /workflows/{name}/runs`, `GET /runs/{runId}`.
- **Read:** spec §2.2, §2.5, NFR-3, NFR-13; state-machine §1; design §2 to §4; decisions D-003, D-006, D-015, D-038, D-044, D-045, D-049 to D-052.
- **Tests:** T-30 to T-38.
- **Not doing:** claim, complete, real run status.

## 03-claim: Claim runnable steps
- **Delivers:** `ClaimOrder`, `unmetDependencies` and the ready set filled when a run is created, `Run.claim` taking steps from the ready set, `Run.hasRunnableSteps()` (D-054), `Run.version`, `RunRepository.save` and the one `RunService` method for changes (D-051), the lock stored with the run and `RunLocks` removed (D-057), the platform ownership ArchUnit rule (D-056), `POST /runs/{runId}/claims`, structured log line for T1.
- **Read:** spec §1, §2.3, R-1, R-3, R-5, R-6, NFR-1, NFR-14; state-machine §2 (start, T1), §4, §5; design §1 (platforms), §2, §3, §4, §5 (readiness, claim within one run); decisions D-002, D-003, D-007, D-011, D-012, D-038, D-039, D-045, D-051, D-054, D-056, D-057, D-059.
- **Tests:** T-40 to T-54.
- **Not doing:** completion, retries, blocking, claim from any run (slice 05b). A claim on a finished run needs no special case: its ready set is empty (design §5, D-054). Slice 05 tests it (T-87).

## 04-complete: Complete step attempt and retries
- **Delivers:** `Run.complete` with the D-017 check order, T2, T3, T4, the reverse dependency map in `Run`, T2 updating dependents' `unmetDependencies` and the ready set, T3 putting the step back in the ready set (D-054), `POST /runs/{runId}/steps/{stepId}/completions`, completion response, log lines.
- **Read:** spec §2.4, R-4; state-machine T2 to T4, §4; design §2, §5 (readiness, complete); decisions D-010, D-017, D-019, D-023, D-038, D-045, D-054, D-061.
- **Tests:** T-60 to T-76.
- **Not doing:** blocking dependents (T5) and full run status; a `failed` step simply stays failed for now.

## 05-blocking-run-status: Blocking propagation and run status
- **Delivers:** the T5 cascade on the reverse dependency map (built in slice 04), with the assertion that no blocked step is in the ready set (D-054), full run status rules, tests that a claim on a finished run returns `[]` with no special case, because its ready set is empty (T-87, D-007, D-054).
- **Read:** spec R-2, R-7; state-machine §2 (T5), §3, §4; design §5; decisions D-004, D-007, D-016, D-054.
- **Tests:** T-80 to T-90.
- **Not doing:** new endpoints.

## 05b-claim-any-run: Claim from any run
- **Goal:** no worker waits while any run has a runnable step, and no run is left waiting.
- **Delivers:** `RunService.runsWithRunnableSteps()` and `RunService.tryClaim` (both `tryLock`), `DispatchService` with its `lastServed` map and turn counter (D-058), `POST /claims`.
- **Read:** spec §1, §2.3, §2.8, R-3, R-8, NFR-2, NFR-22, NFR-23; state-machine §4 (I-10), §5; design §1 (platforms), §2, §3, §4, §5 (claim from any run); decisions D-038, D-039, D-045, D-051, D-054, D-056, D-058.
- **Tests:** T-91 to T-98.
- **Not doing:** long polling, leases, priority across runs (design §8).
- **Why here and why 05b:** a run's readiness changes on claim, complete and blocking, so dispatch is built once all three exist. The number keeps the open issues and handoffs that name slice 06 correct (D-058).

## 06-hardening: Acceptance tests and hardening
- **Delivers:** golden scenario tests, stress and randomized invariant tests, body size limit, logging check, performance sanity check, optional metrics. Also the four `deferred` GitHub issues that name this slice (scope ruling at research, 2026-12-15): line coverage of `domain` measured with a build check (NFR-19, #6); request method and path in the `unexpected_error` log line, and a cap on the path echoed in `ENDPOINT_NOT_FOUND` (#3); the standard error body for an encoded `/` or `\` in a URL, or the exception recorded in D-027's terms (#5); the body-limit error in the standard body, and a re-check that the finished API can't trigger the D-027 gaps (#2).
- **Read:** spec §2.8, §4.2, §6, NFR-1 to NFR-19, NFR-22, NFR-23; state-machine §4; design §5, §6, §7; decisions D-027, D-039, D-041, D-045, D-054, D-056, D-058; GitHub issues #2, #3, #5, #6.
- **Tests:** T-100 to T-112.
- **Not doing:** new behaviour, except the error-handling changes from issues #2, #3 and #5, each made through a decision entry. Bugs found here are fixed with a regression test and noted in the handoff.

## 07-readme: README and design write-up
- **Delivers:** README with: how to run and test, API examples (curl), in-memory storage choice and why, every assumption (link decisions), trade-offs, and the production evolution summary (design §8).
- **Read:** decisions.md (all active), tradeoffs.md, design §8, STATUS.md.
- **Checklist:** README covers each exercise deliverable (run instructions, storage choice, assumptions, trade-offs); every added assumption (`docs/tradeoffs.md`, "Beyond the exercise") is listed; follow-up questions each have a short answer; commands in the README actually work from a fresh clone.
- **Not doing:** code changes, except fixing anything the README review exposes.

## 08-run-restore: Run restore and store-owned locking
- **Goal:** make "a database adapter replaces the in-memory one without touching the domain" true (D-072), found by a post-submission evaluation.
- **Delivers:** `RunSnapshot`, `Run.snapshot()`, `Run.restore` with its reachability checks; `RunRepository` with `exists`, `read`, `update` and `LockMode` in place of `findById`, `findLock` and `save`; `RunService` on the new port; a test-only snapshot store.
- **Read:** state-machine §4, §5; design §2, §3, §4, §8.1; decisions D-051, D-057, D-060, D-061, D-063.
- **Tests:** T-113 to T-116.
- **Not doing:** a real database adapter, behaviour changes visible through the API.

## 09-presentation: Readable README and diagrams
- **Goal:** make the submission quick to read and make the production scaling story explicit and visual, found by a post-submission evaluation.
- **Delivers:** README reorganised around an at-a-glance table, Mermaid diagrams (example workflow, step state machine, worker flow, architecture, production topology, one claim in PostgreSQL), a "Scaling in production" section (today vs production per concern, staged path), the curl walk-through folded into `<details>`; Mermaid in place of the ASCII diagrams in design §1 and state-machine §2; a topology diagram opening design §8.
- **Read:** README.md, design §1 and §8, state-machine §2, tradeoffs.md.
- **Checklist:** every Mermaid block renders; every README anchor and file link resolves; every test class the README names exists and covers what it is credited with; no content dropped from the old README; no new behaviour claimed beyond design §8.
- **Not doing:** code changes, decisions, new design. Docs presentation only.
