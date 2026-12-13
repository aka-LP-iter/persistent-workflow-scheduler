# Progress: 01-register (register workflow definition)

Updated by the implement session after every step, so a new session can resume.

## Before phase 2
- [ ] Human approved or changed proposed D-046 (plan.md, "Decisions needed or made")
- [ ] If approved: D-046 and the docs it affects committed: `<hash>`

## Phase 1: Split the error codes (D-041)
- [ ] Tests written: `GlobalErrorHandlerTest` covers both enums (supporting). T-03 and T-04 unchanged
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 2: Definition types and field rules
- [ ] Tests written: T-09, T-11, T-12, T-13, T-14 (duplicate only), T-15, T-16 (unit), T-22, T-27
- [ ] Code written
- [ ] T-09 checked against a deliberate `new` and a deliberate `::new` (not committed)
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 3: Dependency rules and cycles
- [ ] Tests written: T-14 (plus a cycle), T-17, T-18, T-19, T-20 (unit), T-21, T-26
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 4: Size limits and the cap on details
- [ ] Tests written: T-23
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Phase 5: Storage, service and endpoints
- [ ] Tests written: T-10, T-16 (API), T-20 (API), T-24, T-25, T-29
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] T-25 green 3 times in a row
- [ ] Running app checked with `curl`: register, then read back
- [ ] Committed: `<hash>`

## Phase 6: Strict JSON (D-030, D-038)
- [ ] Tests written: T-28, T-03 (new message)
- [ ] Code written
- [ ] `./mvnw test` green
- [ ] Committed: `<hash>`

## Notes for a resuming session
- Not started. Run Maven with `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw ...`.

## Deviations from plan
- None.
