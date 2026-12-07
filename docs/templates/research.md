---
slice: NN-name
phase: research
git_commit: <short hash at start>
date: YYYY-MM-DD
status: draft | reviewed
---

# Research: <slice name>

## Question
What does this slice need to build, and what in the current code and docs does it depend on?

## Summary
Three to six sentences. What exists, what is missing, the main risk.

## Relevant rules
For each rule this slice must satisfy, cite the source:
- spec §x.y / R-n / NFR-n: <one line>
- state-machine Tn / I-n: <one line>
- decisions D-xxx: <one line>

## What already exists in the code
- `path/to/File.java:line`: what it does and whether this slice reuses it

## What this slice must add
- New types, methods, endpoints, in one line each

## Test-plan rows in scope
- T-xx: <case>

## Risks and open questions
- Anything ambiguous, conflicting between docs, or conflicting between docs and code. If any conflict exists, STOP and report it instead of planning around it.
