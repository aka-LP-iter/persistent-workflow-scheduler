# Handoff: 09-presentation (readable README and diagrams)

Written at close. A post-submission, docs-only slice. No code, tests, API or decisions changed.

**Process note:** research, plan and progress phases skipped at the human's choice, as in slice 08. Branched from `slice-08-run-restore`, which merged into `main` as #21 before this pull request opened.

## Built
- `README.md` reorganised: at-a-glance table and contents line; "How it works" with the example workflow graph, step state diagram, run status table and worker sequence; "Architecture" diagram of layers and platforms; error status table; curl walk-through folded into `<details>`; "Storage and consistency today" as a concern / mechanism / proving test table; new **"Scaling in production"** section (topology diagram, today-vs-production table per concern with design §8 references, one claim in PostgreSQL as a sequence diagram, a five-stage path); tests as a table.
- `docs/design.md`: §1 diagram in Mermaid; §8 opens with the target topology.
- `docs/state-machine.md`: §2 diagram in Mermaid.

## Tests added
- None. `./mvnw test` unaffected (no code change).

## Deviations from plan
- No plan existed (process note).

## Decisions made or changed
- None.

## Next slice must know
- **Diagrams are Mermaid**, rendered by GitHub. Check any edit by rendering it (Mermaid 11); quote labels that contain parentheses, commas or `<br/>`.
- **The README's "What changes" table mirrors design §8 and tradeoffs.md.** A change to the production design updates all three.
- The README's test table and "Storage and consistency today" name test classes; keep them in step when tests move.

## Open issues
- None.
