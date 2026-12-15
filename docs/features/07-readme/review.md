---
slice: 07-readme
phase: review
branch: slice-07-readme
reviewed_head: 9f03ec7
date: 2026-12-15
---

# Review: 07-readme

## Summary
**No must-fix items.** The README covers every deliverable the assessment asks for (how to run, storage choice, assumptions, trade-offs), answers the "Notes" item on safe claims with many workers, and gives a short answer to each of the four follow-up questions. Nothing in it contradicts `docs/assessment.md` (D-053). Two **should fix** items are small wording fixes in `README.md`; the rest are nits.

`./mvnw test` (JDK 21): **805 tests, 0 failures, 0 errors, 0 skipped; all coverage checks met; BUILD SUCCESS.**

## Scope checked
- `git log --oneline main..HEAD`: 9 commits (research, plan, plan approved, phases 1 to 4, length accepted).
- `git diff main...HEAD --stat`: `README.md`, `docs/features/07-readme/{research,plan,progress}.md`, and `docs/tradeoffs.md` (+1 row, "Claim order across runs", approved at research, `7d789b0`). No Java, test or config change.
- Because no code changed, the code-focused checks hold trivially: no test-plan rows for this slice (`test-plan.md`, "Slice 7"); no transition, guard, error code or check order changed; invariants I-1 to I-9 and the per-run lock (D-003) are untouched; no design-rule change.

## Checks against the sources
| Check | Result |
|---|---|
| Assessment deliverables: run, storage, assumptions, trade-offs | `README.md:5-29`, `:142-147`, `:149-172`, `:174-186` |
| Assessment "Notes" item (in-memory: safe claims with many workers) | `README.md:145-147` |
| Four follow-up questions answered | `README.md:191-197`, consistent with `design.md` §8.1 to §8.4 |
| "Beyond the exercise" rows, 13 of 13 | `README.md:154-166` match `tradeoffs.md:12-24` |
| Decision ids cited (24) all exist and are **Active** | checked against `decisions.md` |
| Assessment wording not contradicted (D-053) | claim order, maxAttempts, blocked propagation, run statuses, sort by `stepId`, idempotent start all stated consistently; the per-run claim order (`README.md:166`) is the approved ruling recorded in `tradeoffs.md:24` |
| Endpoint table vs spec §2 | `README.md:34-43` matches spec §2.1 to §2.8 (8 rows incl. health) |
| Error statuses | `README.md:49` matches spec §4.2 (`STEP_NOT_IN_PROGRESS`, `WORKER_MISMATCH`, `ATTEMPT_MISMATCH` all 409; `WORKFLOW_ALREADY_EXISTS` 409, spec §2.1) |
| Limits (`README.md:157`) | match D-039, D-045 |
| Max 100 details (`README.md:45`) | matches spec §4.1 / D-040 |
| Run-failed rule (`README.md:160`) | matches D-004 and `state-machine.md` §3 |
| Versions (`README.md:3,6`) | Spring Boot 4.2.0 (`pom.xml:9`), Maven 3.10.2 (`.mvn/wrapper/maven-wrapper.properties:3`) |
| Clone URL (`README.md:14`) | matches `git remote -v` |
| Test claims (`README.md:207-213`) | `AcceptanceScenarioTest` has T-100, T-101 (success) and T-102 (failure); `RunRandomizedTest` `SEEDS = 200`; `ArchitectureTest` has the D-056 owner rule; `RunServiceTryClaimTest` and `ConcurrentDispatchTest` cover `tryLock`; T-107 numbers match `06-hardening/handoff.md:20`; 805 tests confirmed by this run |
| Curl examples | not re-run by this review; `progress.md` records 13 of 13 matching on two fresh clones. The responses shown agree with the assessment's example claims (`load-model#1`; `validate-schema#1, write-audit#1`; `validate-schema#2`) |

## Must fix
None.

## Should fix
1. **"Every error code" points at only part of the list.** `README.md:32` says "every error code: `docs/spec.md` §2 and §4.2". The definition error codes (`WORKFLOW_NAME_REQUIRED`, `DUPLICATE_STEP_ID`, `DEPENDENCY_CYCLE`, …) are in spec §4.1 (`docs/spec.md:156-182`), not §4.2. Suggest "§2 and §4".
2. **"Not built" line promises more than the production section gives.** `README.md:172` lists "a UI, durable storage, cancelling runs, workflow versioning, manual retries, long polling" and says "The production section below says how each would be added." The production section (`README.md:188-199`) covers durable storage, versioning, manual retries and long polling, but not a UI or cancelling runs, and `docs/design.md` §8 has no section on cancelling either (`grep -i cancel docs/design.md` finds nothing). Suggest: "The production section below covers storage, versioning, manual retries and long polling." (The same over-claim exists in `docs/spec.md:279`, "`design.md` covers how each would be added"; that is pre-existing and outside this slice, so it is listed as an open issue, not a fix here.)

## Nits
1. **Issue references are not links.** `README.md:166` ("issue #16") and `README.md:202` ("issue #18"): GitHub does not auto-link `#16` inside a rendered `.md` file. Suggest full links to `https://github.com/aka-LP-iter/persistent-workflow-scheduler/issues/16` and `/18`.
2. **`progress.md` is not quite final.** `docs/features/07-readme/progress.md` phase 4 still has `- [ ] Committed: <hash>` (should be `39fb262`), and "Notes for a resuming session" still says other sections are placeholders until phase 4, which is no longer true.
3. **JDK hint for a missing runtime.** `README.md:8` says to check `java -version`; on macOS without any JDK, `./mvnw` fails with "Unable to locate a Java Runtime" (seen during this review, before setting `JAVA_HOME`). The README already gives the fix; optionally quote that message so a reader recognises it.

## Open issues (outside this slice)
- `docs/spec.md:279` (§7) says `design.md` covers how each out-of-scope item would be added, but `design.md` has nothing on cancelling runs or a UI. Either add a line to design §8 or narrow the spec sentence, through the usual doc change.
