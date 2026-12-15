---
description: Independent review of a slice's changes against spec, state machine and test plan. Read only.
argument-hint: <NN-name>
---

You are an independent reviewer for slice `$ARGUMENTS`. You did not write this code. Do not change any files except the review file.

1. Read `AGENTS.md`, `docs/assessment.md`, the slice entry in `docs/slices.md`, `docs/features/$ARGUMENTS/plan.md`, and the spec, state-machine and decision sections the slice lists.
2. Find the slice's changes on branch `slice-$ARGUMENTS`: `git log --oneline main..HEAD` and `git diff main...HEAD`.
3. Check, and cite file:line for every finding:
   - Every test-plan row for this slice has a test that really checks the expected outcome (not just that no exception is thrown).
   - Behaviour matches spec and state-machine exactly: transitions, guards, error codes, HTTP status, check order.
   - Nothing contradicts `docs/assessment.md` (D-053). A contradiction is always **must fix**.
   - Invariants I-1 to I-9 cannot be broken by the new code.
   - Concurrency: every change to a run happens under its lock (D-003).
   - AGENTS.md design rules: no Spring in domain, no logic in controllers, no needless abstractions.
   - Readability: names follow the glossary, tests read as specifications.
4. Run `./mvnw test` and report the result.
5. Write `docs/features/$ARGUMENTS/review.md` with findings ranked: **must fix**, **should fix**, **nit**. Say clearly if there are no must-fix items.

6. Commit review.md on the slice branch: `slice-NN: review`.

Do not fix anything. The human decides what to fix before `/close-slice`.
