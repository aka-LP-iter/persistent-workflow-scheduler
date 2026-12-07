---
description: Implement phase for one slice. Follows the approved plan, tests first, tracks progress.md.
argument-hint: <NN-name>
---

You are running the IMPLEMENT phase for slice `$ARGUMENTS`.

0. Confirm you are on branch `slice-$ARGUMENTS` (`git branch --show-current`). If not, stop and ask the human.
1. Read `AGENTS.md`, `docs/features/$ARGUMENTS/plan.md` and `docs/features/$ARGUMENTS/progress.md`. If the plan's status is not `approved`, stop and ask the human.
2. Resume from the first unchecked item in progress.md. Do not redo finished phases.
3. For each phase:
   a. Write the tests listed for the phase first, with test IDs in the display names. Run them and confirm they fail for the right reason.
   b. Write the code to make them pass. Stay within the phase's listed changes.
   c. Run `./mvnw test`. The whole suite must be green, not just the new tests. Concurrency tests: run them three times.
   d. Tick the items in progress.md and commit: `slice-NN: phase N <name>`.
4. If the plan is wrong or incomplete (a test cannot pass without changing the design, a rule conflicts, something out of scope is needed): stop, write it under "Deviations from plan" in progress.md, and ask the human. Do not improvise a different design.
5. Do not change spec, state-machine, design, test-plan or decisions here. Changes go through the human and `/close-slice`.

End with: phases completed, test count, anything deviating from the plan, and whether the slice is ready for `/review-slice`.
