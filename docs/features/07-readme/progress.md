# Progress: 07-readme

Updated by the implement session after every step, so a new session can resume.

No test-plan rows in this slice. "Verification" replaces "Tests written" (see plan.md).

## Phase 1: Run instructions, layout and docs map
- [x] Verification first: fresh clone in the scratchpad, commands run with and without `JAVA_HOME` (without: macOS "Unable to locate a Java Runtime"; with: 805 green, `-Dtest=RunClaimTest` 25 green, health `{"groups":["liveness","readiness"],"status":"UP"}` on 8080)
- [x] README sections 1, 2, 10, 11 written (test count and coverage measured fresh: 805 tests, 48 classes, `domain` lines 360 of 361 = 99.72 %)
- [x] `./mvnw test` green
- [x] Committed: `26df1f5`

## Phase 2: API and walk-through
- [x] Verification first: scratchpad curl script against a running service
- [x] README sections 3, 4 written (responses copied from the service)
- [x] Every curl example matches its shown response (scratchpad checker runs each README curl as written on a fresh service: 13 of 13 match status and body)
- [x] `./mvnw test` green
- [x] Committed: `226fff1`

## Phase 3: Storage, assumptions, trade-offs, production evolution
- [x] Verification first: source checklist (13 "Beyond the exercise" rows, 4 follow-up questions, Notes item, NFR-10, NFR-20): 13 of 13 rows, 4 of 4 answers, Notes in "Storage choice", NFR-10 and NFR-20 stated
- [x] README sections 5, 6, 7, 8, 9 written (plus one "Not built" line from spec §7)
- [x] Every cited decision id is Active (24 of 24, checked by script against `decisions.md`); `/actuator/metrics` only named as not exposed
- [x] `./mvnw test` green
- [x] Committed: `7dc92cf`

## Phase 4: Final pass from a fresh clone
- [x] Placeholders removed, links checked (9 relative `docs/` links exist; one in-page anchor `#api`)
- [x] Second fresh clone (at `7dc92cf`): every command and curl example run top to bottom: 805 green, `-Dtest=RunClaimTest` 25 green, coverage report present, health UP, 13 of 13 curl examples match
- [x] Length and diff scope checked: 234 lines (under the 250 to 350 budget, see Deviations); diff against `main` also shows `docs/tradeoffs.md` (+1 line), which is the research-phase row approved by the human (`7d789b0`), not a change of this phase
- [x] `./mvnw test` green
- [ ] Committed: `<hash>`

## Notes for a resuming session
- All four phases done. Ready for `/review-slice 07-readme`. Other sections are placeholders (`_To be written (phase N)._`) until phase 4.

## Deviations from plan
- README is 234 lines, below the plan's 250 to 350 line budget. Every checklist item is covered; padding to reach the lower bound would work against the assessment's "short README". Accepted by the human (2026-12-15).
- One line added beyond the plan's section list: "Not built" under Assumptions, from spec §7 (out of scope). No behaviour change.
