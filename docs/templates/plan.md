---
slice: NN-name
phase: plan
based_on: docs/features/NN-name/research.md
git_commit: <short hash>
date: YYYY-MM-DD
status: draft | approved
---

# Plan: <slice name>

## Overview
What this slice delivers, in two or three sentences.

## Current state
What exists now, with file references from research.md.

## What we're NOT doing
- Explicit list. Anything not here or in the phases is out of scope.

## Approach
The design in a short paragraph. Name the classes and where they live. Reference design.md sections.

## Phase 1: <name>
**Changes**
- `path/File.java`: what changes (code sketch only where it removes ambiguity)

**Tests first**
- `ClassNameTest`: T-xx, T-yy

**Success criteria**
- [ ] `./mvnw test` green
- [ ] <specific behaviour check>

## Phase 2: <name>
(same structure)

## Decisions needed or made
- None, or proposed D-xxx entries with one-line rationale. The human approves before implementation.

## Test-plan coverage check
| Test ID | Phase | Test class |
|---|---|---|
| T-xx | 1 | ... |
