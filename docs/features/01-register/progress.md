# Progress: 01-register (register workflow definition)

Updated by the implement session after every step, so a new session can resume.

## Before phase 2
- [x] Plan and D-046 approved by the human on 2026-12-13
- [x] D-046 and the docs it affects committed (commit `slice-01: plan approved, D-046 ...`)

## Phase 1: Split the error codes (D-041)
- [x] Tests written: `GlobalErrorHandlerTest` covers both enums (supporting). T-03 and T-04 unchanged
- [x] Code written
- [x] `./mvnw test` green (18 tests)
- [x] Committed: `794b5e2`

## Phase 2: Definition types and field rules
- [x] Tests written: T-09, T-11, T-12, T-13, T-14 (duplicate only), T-15, T-16 (unit), T-22, T-27
- [x] Code written
- [x] T-09 checked against a deliberate `new` and a deliberate `::new` (not committed)
- [x] `./mvnw test` green (52 tests)
- [x] Committed: `5bfe9be`

## Phase 3: Dependency rules and cycles
- [x] Tests written: T-14 (plus a cycle), T-17, T-18, T-19, T-20 (unit), T-21, T-26
- [x] Code written
- [x] `./mvnw test` green (64 tests)
- [x] Committed: `91a8d00`

## Phase 4: Size limits and the cap on details
- [x] Tests written: T-23
- [x] Code written
- [x] `./mvnw test` green (72 tests)
- [x] Committed: `e532634`

## Phase 5: Storage, service and endpoints
- [x] Tests written: T-10, T-16 (API), T-20 (API), T-24, T-25, T-29
- [x] Code written
- [x] `./mvnw test` green (81 tests)
- [x] T-25 green 3 times in a row
- [x] Running app checked with `curl`: register, then read back
- [x] Committed: `d115b94`

## Phase 6: Strict JSON (D-030, D-038)
- [x] Tests written: T-28, T-03 (new message)
- [x] Code written
- [x] `./mvnw test` green (92 tests)
- [x] Committed: the commit `slice-01: phase 6 strict JSON`

## After review: fix findings 1 to 4 of review.md
- [x] Tests written first: T-08 (new), T-24, T-28 and T-03 (new message)
- [x] Finding 1: `Accept` header ignored, always JSON (D-047, `api/WebConfig`)
- [x] Finding 2: blank strings in number fields are `MALFORMED_REQUEST` (D-030)
- [x] Finding 3: repeated JSON fields are `MALFORMED_REQUEST` (D-048)
- [x] Finding 4: tests added. Each of the three deliberate bugs is now caught
- [x] `./mvnw test` green (105 tests), T-25 green 3 times in a row, running app checked with `curl`
- [x] Committed: the commit `slice-01: fix review findings 1 to 4`
- [x] Nits 5 to 9 fixed: the commit `slice-01: fix review nits` (comments and test names only)

## Notes for a resuming session
- All six phases, the review and its fixes are done. Next: `/close-slice 01-register`.
- The Spring context and its storage are shared between API test classes, so every test uses its own workflow name.
- Run Maven with `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw ...`.

## Deviations from plan
- After the review only: D-047 and D-048, with `api/WebConfig` and two more rules in `api/JacksonConfig`.
