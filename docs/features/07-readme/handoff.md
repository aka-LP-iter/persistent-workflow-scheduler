# Handoff: 07-readme (README and design write-up)

Written at close. This is the last slice in `docs/slices.md`; the next reader is a reviewer or a later maintainer, not another planned slice.

## Built
No code change. Documentation only:
- `README.md` (234 lines): quick start, API table, curl walk-through of the exercise scenario, storage choice, assumptions (the 13 "Beyond the exercise" rows plus "Not built"), trade-offs, production evolution (short answers to the four follow-up questions), known behaviour, tests and quality, project layout and docs map.
- `docs/tradeoffs.md`: one row added to "Beyond the exercise", "Claim order across runs" (the slice 05b ruling, approved by the human at research, `7d789b0`).

## Tests added
- None (`test-plan.md`, "Slice 7: No tests"). The suite is unchanged: 805 tests, all green; `domain` line coverage 99.72 %.
- Verification instead of tests: two fresh clones; every README command run as written; a scratchpad checker ran all 13 curl examples against a fresh service, 13 of 13 matching status and body.

## Deviations from plan
- README is 234 lines, under the plan's 250 to 350 budget. Every checklist item is covered; accepted by the human (2026-12-15).
- One line added beyond the plan's section list: "Not built" under Assumptions, from spec §7.

## Decisions made or changed
- None. No behaviour changed. The claim-order row in `tradeoffs.md` records an existing ruling (D-058, issue #16), so by the human's ruling it needs no decision entry.

## Next slice must know
- **The README is generated from other docs, not a source of truth.** Its assumptions table mirrors `tradeoffs.md` "Beyond the exercise" one-to-one, its API table mirrors spec §2, its error statuses mirror spec §4, and its production section condenses design §8. A change to any of those must update the README in the same commit, or they drift.
- **Curl responses in the README are real output.** They depend on run ids starting at `run-1` on a fresh service and on the order of the walk-through. A change to response bodies, id format or the scenario needs the walk-through re-run, not hand-edited.
- **Numbers to refresh if code changes:** test count (805) and coverage (99.72 %) in "Tests and quality"; T-107 timings are quoted from the slice 06 handoff, labelled as such.
- **Every decision id the README cites (24) is Active.** If one is superseded, update the README line that cites it.
- **Java is not on this Mac's default PATH:** `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`. Without it, `./mvnw` fails with "Unable to locate a Java Runtime".
- **Review should-fix S-1, S-2 and nits N-1, N-3 were not applied** (wording only); they are listed on the pull request.

## Open issues
- `docs/spec.md` §7 says `design.md` covers how each out-of-scope item would be added, but `design.md` has nothing on cancelling runs or a UI. Either add a line to design §8 or narrow the spec sentence, as a doc change. Pick up: a follow-up docs change after slice 07 (no planned slice remains).
