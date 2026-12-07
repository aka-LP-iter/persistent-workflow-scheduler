---
description: Plan phase for one slice. Writes plan.md from research.md, no code.
argument-hint: <NN-name>
---

You are running the PLAN phase for slice `$ARGUMENTS`. Do not write or change any code.

0. Confirm you are on branch `slice-$ARGUMENTS` (`git branch --show-current`). If not, stop and ask the human.
1. Read `AGENTS.md`, `docs/STATUS.md`, and `docs/features/$ARGUMENTS/research.md`. If research.md has any **CONFLICT** that is not marked resolved, stop and ask the human.
2. Read the docs the research cites: the relevant sections of spec, state-machine, design, and the Active decisions. Read the code files the research points to.
3. Write `docs/features/$ARGUMENTS/plan.md` using `docs/templates/plan.md`:
   - Phases small enough that each ends with green tests and a commit.
   - Tests first in every phase, named by test ID.
   - "What we're NOT doing" must reflect the slice's "Not doing" in `docs/slices.md`.
   - The coverage table must include every test-plan row for this slice. Missing rows mean the plan is incomplete.
   - Follow the design rules in AGENTS.md (aggregate, pure domain, YAGNI).
4. If the plan needs a decision that is not already in `docs/decisions.md`, list it under "Decisions needed" with a recommendation. Do not add it to decisions.md yourself; the human approves first.
5. Copy `docs/templates/progress.md` to `docs/features/$ARGUMENTS/progress.md` and fill in the phase names and test IDs.
6. Commit: `slice-NN: plan`.

End with: the phases in one line each, any decisions needed, and anything you were unsure about. The human reviews and approves plan.md before `/implement-slice`.
