# Build plan: slices

Each slice is a thin, end-to-end piece that ends with green tests and a commit tagged `slice-NN`. Work happens in `docs/features/<NN-name>/`. Do not start slice N+1 until slice N is closed.

Each slice lists the docs to read, so a fresh session reads only what it needs.

---

## 00-skeleton: Walking skeleton
- **Goal:** a buildable Spring Boot project with the agreed structure and guard rails, so later slices only add behaviour.
- **Delivers:** Maven wrapper project (Java 21, latest stable Spring Boot, pinned in STATUS.md), packages from AGENTS.md, `ErrorCode` + `DomainException` + `GlobalErrorHandler` with the standard error body, Actuator health, ArchUnit rules, JUnit 5 + AssertJ, `.gitignore` already present.
- **Read:** spec §2 (error body), §2.6, §4.2 (`MALFORMED_REQUEST`), NFR-11, NFR-17, NFR-21; design §1, §6.
- **Tests:** T-01 to T-04 (T-04 added by D-027).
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
- **Delivers:** `ClaimSelector`, `Run.claim`, `Run.version`, `RunRepository.save` and the one `RunService` method for changes (D-051), `POST /runs/{runId}/claims`, structured log line for T1.
- **Read:** spec §2.3, R-1, R-3, R-5, R-6, NFR-1, NFR-14; state-machine T1, §4, §5; design §4, §5 (claim); decisions D-002, D-003, D-007, D-011, D-012, D-038, D-039, D-044, D-045, D-051.
- **Tests:** T-40 to T-51.
- **Not doing:** completion, retries, blocking. (Claim-on-finished-run returns `[]` once run status exists for real; the check can be written now and fully tested in slice 5.)

## 04-complete: Complete step attempt and retries
- **Delivers:** `Run.complete` with the D-017 check order, T2, T3, T4, `POST /runs/{runId}/steps/{stepId}/completions`, completion response, log lines.
- **Read:** spec §2.4, R-4; state-machine T2 to T4, §4; design §5 (complete); decisions D-010, D-017, D-019, D-023, D-038, D-045.
- **Tests:** T-60 to T-73.
- **Not doing:** blocking dependents (T5) and full run status; a `failed` step simply stays failed for now.

## 05-blocking-run-status: Blocking propagation and run status
- **Delivers:** the reverse dependency map in `Run` and the T5 cascade on it, full run status rules, claim on finished run returns `[]`.
- **Read:** spec R-2, R-7; state-machine §2 (T5), §3, §4; design §5; decisions D-004, D-007, D-016.
- **Tests:** T-80 to T-89.
- **Not doing:** new endpoints.

## 06-hardening: Acceptance tests and hardening
- **Delivers:** golden scenario tests, stress and randomized invariant tests, body size limit, logging check, performance sanity check, optional metrics.
- **Read:** spec §6, NFR-1 to NFR-16; state-machine §4; design §7.
- **Tests:** T-100 to T-108.
- **Not doing:** new behaviour. Bugs found here are fixed with a regression test and noted in the handoff.

## 07-readme: README and design write-up
- **Delivers:** README with: how to run and test, API examples (curl), in-memory storage choice and why, every assumption (link decisions), trade-offs, and the production evolution summary (design §8).
- **Read:** decisions.md (all active), tradeoffs.md, design §8, STATUS.md.
- **Checklist:** README covers each exercise deliverable (run instructions, storage choice, assumptions, trade-offs); every added assumption (`docs/tradeoffs.md`, "Beyond the exercise") is listed; follow-up questions each have a short answer; commands in the README actually work from a fresh clone.
- **Not doing:** code changes, except fixing anything the README review exposes.
