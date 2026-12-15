# Progress: Blocking propagation and run status

Updated by the implement session after every step, so a new session can resume.

## Phase 1: Run status derived from step statuses (R-7, I-8)
- [x] Tests written: T-84 (U), T-85 (U, single step), T-86, I-8 in `ReadinessOracle`, T-63 updated
- [x] Code written
- [x] `./mvnw test` green
- [x] Committed: `21348f3`

## Phase 2: T5 blocking cascade and the late-success fix
- [x] Tests written: T-80, T-81, T-82 (with late success, issue #13), T-83, T-85 (U, blocked), T-88, T-90, `StepStateTest` guards, I-5 in `ReadinessOracle`, T-62 updated
- [x] Code written
- [x] `./mvnw test` green
- [x] Committed: `a4640d5`

## Phase 3: Log lines for blocked steps (D-062 option A, approved)
- [x] D-062 added to `decisions.md`, Affects docs updated
- [x] Tests written: T-81 (log), T-88 (log), `TransitionLogTest`
- [x] Code written
- [x] `./mvnw test` green
- [x] Committed: `77aa86c`

## Phase 4: API checks for finished runs
- [x] Tests written: T-84 (A), T-85 (A), T-87, T-89
- [x] Code written (none needed; the tests passed on first run, the behaviour comes from phases 1 to 3)
- [x] `./mvnw test` green (479 tests; concurrency tests run 3 times, all green)
- [x] Committed: `3a23336`

## Review fix S-1: all-or-nothing when an internal guard fails (state-machine §5)
- [x] Tests written: `RunCompleteAtomicityTest` (T4 + T5 cascade and T2, each with a dependent forced into `in_progress`); both failed first, with `a` already changed
- [x] Code written: `Run.complete` checks the guards of every step it will change before changing any. T5 is now a read-only walk (`dependentsToBlock`) and then `block()` on each step; T2 checks every dependent before `succeed()`. `StepState` gains `checkCanBlock()` and `checkCanCountDependencySucceeded()`; `Run` gains a package-private `stepState(id)` for tests
- [x] `./mvnw test` green (481 tests; concurrency tests run 3 times, all green)
- [x] Committed: see `git log` (`slice-05: fix review S-1`)

## Notes for a resuming session
- `./mvnw test` needs `JAVA_HOME=/opt/homebrew/opt/openjdk@21` on this Mac.

## Deviations from plan
- None. (Phase 3's D-062 doc edits were made in this phase as the approved plan says, in their own commit, following slice 04's D-061 precedent.)
