---
slice: 07-readme
phase: plan
based_on: docs/features/07-readme/research.md
git_commit: 7d789b0
date: 2026-12-15
status: approved
---

# Plan: 07-readme (README and design write-up)

## Overview
Replace the placeholder `README.md` with a short README that covers every deliverable the assessment asks for: how to run, the storage choice, assumptions and trade-offs. It also covers the assessment's "Notes" item (safe claims with several workers), a short answer to each "Optional Follow-Up Discussion" question, and curl examples. The README condenses existing docs and links to them; it adds no new rules. No Java, test or config change.

## Current state
- `README.md:1-7`: a placeholder with a work-in-progress note.
- The service is complete: eight endpoints (`api/WorkflowController.java:27,33`, `api/RunController.java:26,36,44,51`, `api/DispatchController.java:21`, plus `GET /actuator/health`), 805 green tests, `domain` line coverage 99.72 % (JaCoCo gate at 90 %, `pom.xml:56-91`).
- The service listens on 8080 (no `server.port` in `src/main/resources/application.properties`). Only `health` is exposed by Actuator (`application.properties:2`, D-071).
- Run tooling: `mvnw` / `mvnw.cmd`, wrapper 3.3.4 in `only-script` mode, which downloads Maven 3.10.2 from Maven Central on first run. A fresh clone needs JDK 21 and network access once.
- Source material, reused and not changed:
  - `docs/tradeoffs.md:10-24` "Beyond the exercise" (13 rows → assumptions), `:26-98` trade-offs by area.
  - `docs/design.md` §3, §4 (storage and locking today), §8.1 to §8.6 (production evolution).
  - `docs/spec.md` §2 (API), §4.2 (error codes), §6 (acceptance scenario), §7 (out of scope), NFR-10, NFR-20, NFR-21.
  - `docs/features/06-hardening/handoff.md:20`: T-107 timings.
- Known behaviour to state: GitHub issue #18 (`GET /workflows/a;b` answers as for `a`), GitHub issue #16 (claim order rule is per run; now a row in "Beyond the exercise").

## What we're NOT doing
- No code changes (`slices.md` 07, "Not doing"). The only exception is a fix for something the README review exposes, and that needs the human's go-ahead first, because it would be a behaviour change with its own decision entry.
- No new tests; the test plan has no rows for this slice (`test-plan.md`, "Slice 7: README").
- Not changing `spec.md`, `design.md`, `tradeoffs.md` or `decisions.md`. The README links to them and must agree with them. If writing the README shows a doc is wrong, stop and report it.
- Not documenting `/actuator/metrics` as an endpoint (D-071), or `/error` (internal).
- Not fixing the matrix-parameter behaviour (#18) or tidying stale GitHub issues #2, #3, #5, #6. Close-slice may raise those with the human.
- Not updating `STATUS.md`; `/close-slice` rewrites it.
- Not adding Docker, a database adapter, an OpenAPI document or a Postman collection.

## Approach
`README.md` is rewritten section by section in four phases. Each section is a table or a few bullets and links to the doc that holds the detail, so the README stays short (budget: 250 to 350 lines) while the checklist in `slices.md` is met. The README must not contradict `docs/assessment.md` (D-053); where we go beyond it, the README says so in the assumptions list, which mirrors "Beyond the exercise" one-to-one.

Section order, final:
1. **Persistent Workflow Scheduler**: one paragraph (what it does, Java 21, Spring Boot 4.2, HTTP service, in-memory storage), link to `docs/assessment.md`.
2. **Quick start**: requirements (JDK 21, `JAVA_HOME`, with the Homebrew path given only as an example; network once for Maven), `git clone`, `./mvnw test`, `./mvnw spring-boot:run` (port 8080), one test class, coverage report path, `mvnw.cmd` on Windows.
3. **API**: endpoint table (method, path, purpose, success status), the error body, a note that ids live in the URL (D-020) while the exercise's example bodies still work because unknown fields are ignored on run endpoints (D-038), links to spec §2 and §4.2.
4. **Walk-through**: the spec §6 scenario as curl commands with the response each returns (register, start, claim, complete, claim, complete twice, claim as `worker-b`, summary), and one `POST /claims` example.
5. **Storage choice**: in-memory behind `WorkflowDefinitionRepository` and `RunRepository` (D-002); lost on restart, one instance only (NFR-10). How claims and updates are safe today: one lock per run, load → domain method → save inside it (D-003, D-057, design §4). With several instances: PostgreSQL behind the same ports and a row lock (`SELECT … FOR UPDATE`), with a link to design §8.1. This answers the assessment's "Notes" item.
6. **Assumptions**: the 13 "Beyond the exercise" rows as a table or bullets, each with its decision id, plus no authentication (D-022, NFR-20) and no leases or timeouts (D-018). Link to `docs/tradeoffs.md`.
7. **Trade-offs**: about six to eight of the most significant, chosen from `tradeoffs.md` (in-memory storage, lock per run, run-fails-only-when-stuck, immediate retry, no leases, claim from any run, 409 on a repeated completion, strict JSON). Link to the full table.
8. **Production evolution**: one short paragraph or bullet list per follow-up question, from design §8.1 to §8.4, then §8.5 (versioning) and §8.6 (long polling) in one line each, with links.
9. **Known behaviour**: matrix parameters (#18); `/actuator/metrics` not exposed (D-071); numbers in the README are snapshots.
10. **Tests and quality**: test count, test-plan IDs in display names, real-thread concurrency tests, the coverage gate, T-107 timings labelled "service level, dev Mac, measured at slice 06 close".
11. **Project layout and docs**: the four packages with one line each, the ArchUnit rule, and a map of `docs/`.

Verification takes the place of tests in this slice: commands are run from a fresh clone in the scratchpad, and every curl example is run against the started service and compared with what the README shows.

## Phase 1: Run instructions, layout and docs map
**Changes**
- `README.md`: sections 1, 2, 10 and 11. The rest stays as headings with a one-line "to be written" note, which phase 4 removes.
- Test count and coverage are read fresh from `./mvnw test` output (surefire totals, `target/site/jacoco/index.html`) at implement time, not copied from STATUS.md.

**Tests first**
- None (no test-plan rows). Verification first: before writing section 2, clone the repository into the scratchpad (`git clone` from the local checkout's branch), unset `JAVA_HOME` and check the failure message a missing JDK gives, then run the commands as the README will show them with `JAVA_HOME` set.

**Success criteria**
- [ ] `./mvnw test` green in the working copy
- [ ] From a fresh clone: `./mvnw test` green and `./mvnw spring-boot:run` answers `GET /actuator/health` with `{"status":"UP"}` on port 8080
- [ ] `./mvnw test -Dtest=RunClaimTest` runs one class as written
- [ ] The coverage report path in the README exists after `./mvnw test`

## Phase 2: API and walk-through
**Changes**
- `README.md`: sections 3 and 4. Responses shown are copied from the running service, formatted for reading, not written by hand.

**Tests first**
- None. Verification first: a throwaway script in the scratchpad (not committed) runs each curl command of section 4 against a freshly started service and prints status and body.

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Every curl command in the README runs as written (copy and paste) and returns the status and body the README shows
- [ ] The endpoint table lists exactly the eight endpoints in the controllers and `GET /actuator/health`, with the status codes from spec §2
- [ ] The claim results match the assessment's example (`load-model#1`; `validate-schema#1, write-audit#1`; `validate-schema#2`)
- [ ] The README sends the exercise's example start-run body (with `workflowName` in it) once, to show it is accepted (D-038), or states it in one sentence

## Phase 3: Storage, assumptions, trade-offs, production evolution
**Changes**
- `README.md`: sections 5, 6, 7, 8 and 9.

**Tests first**
- None. Verification first: a checklist pass over the sources:
  - each of the 13 "Beyond the exercise" rows appears in section 6, with its decision ids
  - each of the four follow-up questions has its own answer in section 8, matching design §8.1 to §8.4
  - section 5 answers the assessment's "Notes" item in its own words
  - NFR-10 (memory only, PostgreSQL path) and NFR-20 (no authentication) are stated

**Success criteria**
- [ ] `./mvnw test` green
- [ ] Every row of `tradeoffs.md` "Beyond the exercise" is listed (13 of 13)
- [ ] Every follow-up question has a short answer (4 of 4)
- [ ] Nothing in the README contradicts `docs/assessment.md`, `spec.md` or `design.md`; every decision id cited exists and is Active in `decisions.md`
- [ ] `/actuator/metrics` is not documented as an endpoint

## Phase 4: Final pass from a fresh clone
**Changes**
- `README.md`: remove the placeholders, tighten wording, check every relative link resolves to an existing file and heading.

**Tests first**
- None. Verification: a second fresh clone of the slice branch after the phase 3 commit; run every command and every curl example top to bottom.

**Success criteria**
- [ ] `./mvnw test` green (once is enough: no concurrency code changed)
- [ ] All `slices.md` 07 checklist items ticked: run instructions, storage choice, assumptions, trade-offs; every "Beyond the exercise" row; every follow-up answer; commands work from a fresh clone
- [ ] Length within 250 to 350 lines; no section repeats another
- [ ] Every relative link (`docs/…`) points at a file that exists
- [ ] `git diff main --stat` shows only `README.md` and `docs/features/07-readme/*` changed

## Decisions needed or made
- None that change behaviour, so no new D-xxx entry is proposed.
- Two plan choices for the human to confirm (not decisions under AGENTS.md, since no behaviour changes):
  1. **Numbers in the README.** Recommendation: re-measure the test count and coverage at implement time, and quote T-107 timings from the slice 06 handoff, labelled "service level, dev Mac, at slice 06 close". Re-running T-107 for README numbers adds nothing a reviewer can check.
  2. **Length budget of 250 to 350 lines**, with detail in links. Recommendation: accept; the assessment asks for a *short* README, and the checklist can be met with tables and links.

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| — | — | No test-plan rows for slice 07 (`test-plan.md`, "Slice 7: README. No tests. Checklist in `docs/slices.md`."). The `slices.md` checklist is covered by the success criteria of phases 1 to 4. |

`slices.md` checklist coverage:
| Checklist item | Phase |
|---|---|
| Run instructions | 1, verified again in 4 |
| Storage choice | 3 |
| Assumptions (every "Beyond the exercise" row) | 3 |
| Trade-offs | 3 |
| Each follow-up question answered | 3 |
| API examples (curl) | 2 |
| Commands work from a fresh clone | 1, 2, 4 |
