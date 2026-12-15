---
description: Research phase for one slice. Read only, writes research.md, no code.
argument-hint: <NN-name, e.g. 03-claim>
---

You are running the RESEARCH phase for slice `$ARGUMENTS`. Do not write or change any code.

0. Set up the branch. Run `git status`; if the working tree is not clean, stop and ask the human. Then `git checkout main && git pull`, and create the slice branch: `git checkout -b slice-$ARGUMENTS` (e.g. `slice-03-claim`). If that branch already exists, check it out instead and tell the human.
1. Read, in this order: `AGENTS.md`, `docs/assessment.md`, `docs/STATUS.md`, the Active entries in `docs/decisions.md`, and the previous slice's `docs/features/*/handoff.md` if one exists.
2. Read the entry for `$ARGUMENTS` in `docs/slices.md`. Read only the spec, state-machine, design and decision sections it lists.
3. Explore the current code that this slice will touch or reuse. Record exact file paths and line numbers. Treat the code as the final truth.
4. Find the test-plan rows for this slice in `docs/test-plan.md`.
5. Write `docs/features/$ARGUMENTS/research.md` using `docs/templates/research.md`. Fill in the frontmatter (`git rev-parse --short HEAD`, today's date, status `draft`).
6. If you find a conflict between docs, or between a doc and the code, do not resolve it. Put it at the top of "Risks and open questions", marked **CONFLICT**, and say so in your final message.
7. Commit the research file on the slice branch: `slice-NN: research`.

End with a five-line summary for the human: what exists, what must be added, risks, and any conflicts. The human reviews research.md before `/plan-slice`.
