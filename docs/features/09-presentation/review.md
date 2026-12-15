# Review: 09-presentation

Docs only; no code, test or behaviour change, so no decision entry (AGENTS.md: behaviour changes only through a decision).

**Process note:** like slice 08, this slice skipped the research, plan and progress phases, at the human's choice ("New slice 09, stacked", compressed process). It is branched from `slice-08-run-restore`, which edits the same files; slice 08 merged into `main` (#21) before this pull request opened, so the pull request holds only slice 09's commits.

## Checks
| Check | Result |
|---|---|
| All 9 Mermaid blocks (README 6, design 2, state-machine 1) render with Mermaid 11 | ✅ all OK; topology diagrams inspected visually |
| README anchors (12) resolve to headings | ✅ |
| README links into `docs/` resolve | ✅ |
| Test classes named in "Storage and consistency today" exist and test what they are credited with | ✅ after one fix: "runs never share a lock" was first credited to `ConcurrentStressTest`; now `InMemoryRunRepositoryTest` ("each run has its own lock"), with the stress test on its own row (T-103) |
| Old README content kept | ✅ quick start, API, full walk-through, storage, assumptions, trade-offs, known behaviour, tests, layout and docs; the four follow-up answers are now the "What changes" table, the staged path and design §8 |
| Production claims match design §8 | ✅ every row of the "What changes" table cites its §8 subsection; nothing new is designed here |
| State diagram matches state-machine §2 | ✅ T1 to T5, terminal states |

## Findings
- N-1 (fixed): test credited for per-run locks, above.
- N-2 (fixed): the topology diagram repeated its edge label once per instance; the instances are now one group with one edge.

No open findings.
