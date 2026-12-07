---
description: Close a slice. Writes handoff.md, updates STATUS.md and decisions.md, commits, tags and pushes.
argument-hint: <NN-name>
---

You are closing slice `$ARGUMENTS`.

1. Run `./mvnw test`. If anything fails, stop and report. Do not close a red slice.
2. Confirm every item in `docs/features/$ARGUMENTS/progress.md` is checked and every **must fix** in `review.md` is resolved. If not, stop and list what is missing.
3. Write `docs/features/$ARGUMENTS/handoff.md` from `docs/templates/handoff.md`. At most about one page. Put real effort into "Next slice must know": reuse points, conventions set, traps found.
4. Decisions: for every decision made or changed during this slice (check progress.md "Deviations" and review.md), add an entry to `docs/decisions.md` in the standard format. To change an old decision, add a new entry and mark the old one `Superseded by D-xxx`. Then update every doc listed under **Affects**, in this same commit.
5. Rewrite `docs/STATUS.md`: slice table (this slice ✅ with tag, next slice ⏭), pinned versions, codebase map (packages and key classes as they are now), known gaps, next step.
6. If an agent made the same mistake twice during this slice, add one line to "Lessons learned" in `AGENTS.md`.
7. Commit: `slice-NN: close`. Tag: `git tag slice-NN`. Push: `git push && git push --tags`.

End with: the tag, a three-line summary of what was built, decisions added, and the command to start the next slice.
