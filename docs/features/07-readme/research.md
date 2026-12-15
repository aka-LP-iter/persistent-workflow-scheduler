---
slice: 07-readme
phase: research
git_commit: 0a8b55f
date: 2026-12-15
status: draft
---

# Research: 07-readme (README and design write-up)

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
The service is complete: eight endpoints, 805 green tests, `domain` line coverage 99.72 %. The only thing missing is the README, which today is a four-line placeholder (`README.md:1-7`, "Work in progress"). Nearly all README material already exists in the docs: `tradeoffs.md` has a row for every active decision plus the "Beyond the exercise" table (checked: every active decision appears in it), `design.md` §8.1 to §8.6 answer the four follow-up questions, and spec §2, §4.2 and §6 give the API and the golden scenario. The slice is writing and condensing, not building. The main risks are length (the assessment asks for a *short* README, while the slice checklist asks for every assumption and every follow-up answer) and proving that the run commands work from a fresh clone, since this Mac has no Java on the default `PATH`. No conflicts found.

## Relevant rules
- assessment, "Expected Deliverables": a short README with how to run the solution, in-memory or database-backed storage, assumptions, trade-offs.
- assessment, "Expectations": ability to explain how the design would evolve in production.
- assessment, "Notes": for in-memory storage, explain how claims and updates would be made safe in a multi-worker environment.
- assessment, "Optional Follow-Up Discussion": four questions (claims across instances, persistence and crash recovery, observability/audit/replay, timeouts/stuck steps/manual retries).
- slices.md 07: README covers each deliverable; every row of `tradeoffs.md` "Beyond the exercise" is listed; each follow-up question has a short answer; commands work from a fresh clone. No code changes except fixes the README review exposes.
- spec NFR-10: README states that state is in memory and lost on restart, and the PostgreSQL path.
- spec NFR-20: README states there is no authentication.
- spec NFR-21: `./mvnw test` and `./mvnw spring-boot:run` work on a clean machine with only JDK 21. No Docker.
- spec §2 (all subsections), §4.2: endpoints, bodies, status codes, error codes for the API section.
- spec §6: the acceptance scenario, the natural curl walk-through.
- spec §7: out of scope list.
- design §3, §4: current storage and concurrency (answers the "Notes" question for today's single instance).
- design §8.1 to §8.6: production evolution; §8.1 to §8.4 map one-to-one onto the four follow-up questions.
- D-002: in-memory storage behind repository ports. D-003, D-057: one lock per run, stored with the run.
- D-018: no timeouts or leases. D-022: no authentication.
- D-020, D-038: ids live in the URL, so curl examples differ from the exercise's example bodies; an id in the body is ignored and the URL wins.
- D-053: the assessment outranks every doc; the README must not contradict it.
- D-071: `/actuator/metrics` is not exposed; do not document it. Health is the only Actuator endpoint.
- Slice 05b human ruling (2026-12-15, in `docs/features/05b-claim-any-run/research.md:88-89`, GitHub issue #16): the assessment's claim order rule applies within one run; `POST /claims` orders runs by turns. No decision entry exists; the README must state it.
- GitHub issue #18: `GET /workflows/a;b` answers as for `a` (matrix parameters stripped); README states it as known behaviour.

## What already exists in the code
- `README.md:1-7`: placeholder title, one-line description, "Built with Java 21 and Spring Boot", work-in-progress note. Replaced by this slice.
- Endpoints (the API section's source of truth):
  - `api/WorkflowController.java:27` `POST /workflows`; `:33` `GET /workflows/{workflowName}`
  - `api/RunController.java:26` `POST /workflows/{workflowName}/runs`; `:36` `POST /runs/{runId}/claims`; `:44` `POST /runs/{runId}/steps/{stepId}/completions`; `:51` `GET /runs/{runId}`
  - `api/DispatchController.java:21` `POST /claims`
  - `api/ApiErrorController.java:22` `/error` (internal, not a documented endpoint)
  - `GET /actuator/health`: `src/main/resources/application.properties:2` exposes only `health`.
- `src/main/resources/application.properties`: no `server.port`, so the service listens on 8080. Strict JSON settings (D-030, D-038) and `spring.servlet.multipart.enabled=false` (D-069).
- `pom.xml:9` Spring Boot 4.2.0; `:20` Java 21; `:22`, `:56-91` JaCoCo 0.8.16 with `domain` line coverage minimum 0.90, checked in `./mvnw test`. Report at `target/site/jacoco/index.html`.
- `mvnw` (committed with mode 100755) and `mvnw.cmd`; `.mvn/wrapper/maven-wrapper.properties`: wrapper 3.3.4, `only-script`, Maven 3.10.2 downloaded from Maven Central on first run. So a fresh clone needs network access once, plus JDK 21.
- `.gitignore`: ignores `target/`, the wrapper jar, `.env`, `.mcp.json`. Nothing the README's commands need is ignored.
- Last test run (`target/surefire-reports`, 48 classes): 805 tests, 0 failures, 0 errors, matching STATUS.md.
- Local environment: `/usr/bin/java` finds no runtime; JDK 21 is at `/opt/homebrew/opt/openjdk@21`. Commands must run as `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw …` here.
- Repository: `origin` is `github.com/aka-LP-iter/persistent-workflow-scheduler` (for a clone command in the README).

Doc material the README is built from (reused, not changed):
- `docs/tradeoffs.md:10-24` "Beyond the exercise" (13 rows → assumptions, the last added in this research); `:26-98` trade-offs by area.
- `docs/design.md:127-193` §8.1 to §8.6 (production evolution and the follow-up answers); `:48-67` §3, §4 (today's storage and locking).
- `docs/spec.md:25-141` API; `:184-205` §4.2 error codes; `:251-276` §6 scenario; `:278-279` §7 out of scope.
- `docs/features/06-hardening/handoff.md` "Built" and "Tests added": T-107 timings (claim/complete p99 ≤ 6 µs, summary 19 µs, 999-step cascade 550 µs, claim from any run over 1,000 ready runs 133 µs, 503 µs with 10,000 finished runs) and coverage.

## What this slice must add
- `README.md`, rewritten, with these sections (exact order and wording for the plan):
  - What it is: one paragraph, stack, link to `docs/assessment.md`.
  - How to run: JDK 21 requirement (and how to point `JAVA_HOME` at it), `./mvnw test`, `./mvnw spring-boot:run`, port 8080, `./mvnw test -Dtest=…`, coverage report path, first run downloads Maven. Windows: `mvnw.cmd`.
  - API: the eight endpoints in a table, the error body, a curl walk-through of spec §6 (register, start, claim, complete, summary), and a pointer to spec §2 and §4.2 for codes. Note that ids are in the URL (D-020).
  - Storage choice: in-memory behind `WorkflowDefinitionRepository` and `RunRepository` (D-002), what is lost on restart (NFR-10), and how claims stay safe today (one lock per run, design §4) and with several instances (row lock, design §8.1). This answers the assessment's "Notes" item.
  - Assumptions: the 13 rows of "Beyond the exercise" (including the per-run claim order ruling, #16), plus no authentication (D-022), no leases or timeouts (D-018), ids in URLs (D-020).
  - Trade-offs: a short selection from `tradeoffs.md` with a link to the full table.
  - Production evolution: a short answer to each of the four follow-up questions, from design §8.1 to §8.4, plus versioning (§8.5) and long polling (§8.6), with links.
  - Known behaviour: matrix parameters (#18); `/actuator/metrics` deliberately not exposed (D-071).
  - Tests and quality: test count, test-plan IDs in display names, concurrency tests, coverage gate, T-107 numbers.
  - Project layout and doc map: the four packages and the `docs/` files.
- No Java, test or config change is planned.

## Test-plan rows in scope
- None. `docs/test-plan.md:137-138`: "Slice 7: README. No tests. Checklist in `docs/slices.md`."
- Verification instead (for the plan): clone the repository into the scratchpad and run the README's commands as written; start the service and run every curl example, checking the responses match what the README shows.

## Risks and open questions
No **CONFLICT** found between docs, or between docs and code, for this slice.

- **Length versus "short README".** The assessment asks for a short README; the slice checklist asks for every assumption, every follow-up answer and the API. The plan should keep each section to a table or a few bullets and link to `tradeoffs.md` and `design.md` §8 for detail. A suggested budget for the plan to fix: about 250 to 350 lines.
- **Fresh-clone check needs care.** NFR-21 says "only JDK 21", but the `only-script` wrapper downloads Maven on first run, so network access is also needed; the README should say so. This Mac has no Java on the default `PATH`, so the README must explain `JAVA_HOME` without assuming Homebrew (Homebrew path as an example only).
- **Claim order ruling has no decision entry.** It lived only in `docs/features/05b-claim-any-run/research.md:88-89` and issue #16. **Resolved by the human (2026-12-15):** added as a row in `tradeoffs.md` "Beyond the exercise" (doc only, no behaviour change, so no decision entry), so the README's assumptions list and that table stay one-to-one. That table now has 13 rows.
- **curl examples differ from the exercise bodies.** The exercise sends `workflowName` and `runId` in bodies; we take them from the URL (D-020). D-038 means the exercise bodies still work (the extra fields are ignored). The README should show both facts so a reviewer comparing with the exercise isn't surprised.
- **Numbers in the README go stale.** Test count (805), coverage (99.72 %) and T-107 timings are snapshots from slice 06 on a dev Mac. The README should label them as measured at slice 06 close, or the plan should re-measure at implement time.
- **Read list in `slices.md` is narrower than the README needs.** It lists decisions, tradeoffs, design §8 and STATUS, but the API and storage sections also need spec §2, §4.2, §6, §7 and design §3, §4. I read those; noting it so the plan phase does too.
- **Housekeeping, not conflicts (outside this slice's scope):**
  - `docs/STATUS.md` still says slice 06 is "PR open, tag on merge", but PR #17 is merged and tag `slice-06` exists. Close-slice rewrites STATUS anyway.
  - GitHub issues #2, #3, #5 and #6 (labelled `deferred`, "Pick up in: slice 06") are still open although slice 06's handoff says their work was done. The human may want to close them; this slice does not.
