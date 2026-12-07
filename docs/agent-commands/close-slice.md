---
description: Close a slice. Writes handoff.md, updates STATUS.md and decisions.md, opens the pull request, and after approval merges and tags.
argument-hint: <NN-name>
---

You are closing slice `$ARGUMENTS`. Local git work uses the `git` CLI. GitHub work uses the GitHub MCP server (`github`). The repository is `aka-LP-iter/persistent-workflow-scheduler`.

**Part A: finish the branch**
0. Confirm you are on branch `slice-$ARGUMENTS`. If not, stop and ask the human.
1. Run `./mvnw test`. If anything fails, stop and report. Do not close a red slice.
2. Confirm every item in `docs/features/$ARGUMENTS/progress.md` is checked and every **must fix** in `review.md` is resolved. If not, stop and list what is missing.
3. Write `docs/features/$ARGUMENTS/handoff.md` from `docs/templates/handoff.md`. At most about one page. Put real effort into "Next slice must know": reuse points, conventions set, traps found.
4. Decisions: for every decision made or changed during this slice (check progress.md "Deviations" and review.md), add an entry to `docs/decisions.md` in the standard format. To change an old decision, add a new entry and mark the old one `Superseded by D-xxx`. Then update every doc listed under **Affects**, in this same commit.
5. Rewrite `docs/STATUS.md`: this slice ✅ (tag to be added on merge), next slice ⏭, pinned versions, codebase map as it is now, known gaps, next step.
6. If an agent made the same mistake twice during this slice, add one line to "Lessons learned" in `AGENTS.md`.
7. Commit: `slice-NN: close`. Push the branch: `git push -u origin slice-$ARGUMENTS`.

**Part B: pull request (GitHub MCP server)**
8. Open a pull request from `slice-$ARGUMENTS` into `main`:
   - Title: `Slice NN: <name>`
   - Body: the full contents of `handoff.md`, then a line linking `docs/features/$ARGUMENTS/review.md`.
9. If `review.md` has **should fix** or **nit** items that were not fixed, add one PR comment listing them, so they stay visible.
10. For each item under "Open issues" in `handoff.md`, create a GitHub issue labelled `deferred`, naming the slice that should pick it up. Add the issue links to the PR as a comment.
11. Stop. Give the human the PR link and ask: **"Merge this pull request into main?"** Do not merge without a clear yes.

**Part C: after the human says yes**
12. Merge the pull request through the MCP server using a **merge commit** (not squash or rebase).
13. Locally: `git checkout main && git pull`, then `git tag slice-NN && git push origin slice-NN`. Delete the local branch with `git branch -d slice-$ARGUMENTS`.
14. Confirm `main` is green: `./mvnw test`.

End with: the PR link, the tag, a three-line summary of what was built, decisions added, issues created, and the command to start the next slice.
