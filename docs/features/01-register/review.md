---
slice: 01-register
phase: review
git_commit: 5e8448b
date: 2026-12-13
status: done
---

# Review: 01-register (register workflow definition)

**Result: 1 must fix, 3 should fix, 5 nits.** The validator, storage and concurrency are correct. The problems are all at the HTTP and JSON edge.

## Scope reviewed
- `git log --oneline main..HEAD`: 15 commits, from `b482c7a` to `5e8448b`.
- `git diff main...HEAD`: all production and test code, plus the doc changes.
- Checked against the spec, design and decision sections that slices.md lists for this slice, D-027 and D-028 (error handling), state-machine §4, test-plan T-09 to T-29, and the AGENTS.md rules.

## Test run
`JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test`: **92 tests, 0 failures, 0 errors, BUILD SUCCESS.** `ConcurrentRegistrationTest` then passed 3 times in a row.

Two extra checks, both in a scratch copy outside the repo:
- **Probes with `curl`** on the running app, using about 35 unusual requests. Findings 1 to 3 come from these.
- **13 deliberate bugs**, one at a time, with the full test suite run on each. The tests caught 10, including a non-atomic `saveIfAbsent` (T-25) and a second caller of the `WorkflowDefinition` constructor (T-09). The 3 that survived are in finding 4.

Line coverage of `domain` (NFR-19) was not measured.

## Findings

### Must fix

**1. A client error becomes a 500 when the `Accept` header excludes JSON.**
`api/GlobalErrorHandler.java:60-63`, `api/WorkflowController.java:27-36`

| Request with `Accept: application/xml` | Expected | Actual |
|---|---|---|
| `POST /workflows` with an invalid definition | 400 `INVALID_WORKFLOW_DEFINITION` | **500**, empty body, stack trace logged at ERROR |
| `GET /workflows/nope` (also with `Accept: text/html`) | 404 `WORKFLOW_NOT_FOUND` | **500**, empty body |
| `POST /workflows` with a valid definition | 201, or a 406 that stores nothing | **406, but the definition is stored** |

- **Cause:** Spring can't write the JSON error body for that `Accept` header, so the handler itself fails. Nothing else handles a `DomainException`, so it ends as a 500. Framework errors such as an unknown path still keep their status.
- **Why it matters:** D-027 says a client error is never reported as a 500, and that the current API can't trigger the uncovered cases. With this slice, it can. Every later endpoint would inherit the problem. In the 406 case, a client that retries gets a 409 for a registration it was told had failed.
- **Not affected:** normal browsers and `curl`, because they send `*/*`.
- **Suggested fix:** ignore the `Accept` header and always answer in JSON, through `configureContentNegotiation` with `ignoreAcceptHeader(true)` and a JSON default. Tried in the scratch copy: all three cases gave the right status and body, and the 92 tests stayed green. It needs a decision entry that extends D-027, and a test.

### Should fix

**2. A number sent as a string of spaces is treated as missing, not as a wrong type.**
`src/main/resources/application.properties:5`, `api/JacksonConfig.java:16-21`
- `"priority": "  "` gives `INVALID_WORKFLOW_DEFINITION` with `PRIORITY_REQUIRED`. `"maxAttempts": " "` gives `INVALID_MAX_ATTEMPTS`.
- D-030 requires `MALFORMED_REQUEST` for any string in a number field. `""` is rejected correctly. Jackson handles blank strings by a separate rule and turns them into `null`.
- The request is still a 400 and nothing is stored, so only the error code is wrong.
- **Suggested fix:** for `LogicalType.Integer`, set `setAcceptBlankAsEmpty(false)` and make `EmptyString` fail. Tried, and it works. Add the case to T-28.

**3. A repeated JSON key silently drops dependencies (needs a decision).**
`api/JacksonConfig.java:16-21`
- A step with `"dependencies": ["a"], "dependencies": []` is accepted with 201 and stored with no dependencies. A repeated `steps` key drops the whole first list.
- The spec doesn't mention repeated keys, so this is a gap and not a deviation. But it is the same harm D-038 guards against: a step that runs too early because a dependency vanished.
- **Suggested fix:** enable `StreamReadFeature.STRICT_DUPLICATE_DETECTION`, which gives `MALFORMED_REQUEST`. Tried, and it works. It applies to every endpoint, so it needs a decision entry. The alternative is to accept the behaviour and record that.

**4. Three rules have no test that would catch a regression.**
Each of these deliberate bugs left all 92 tests green:
- **An invalid definition whose name is taken returns 409 instead of 400.** plan.md phase 5 requires 400, and `application/WorkflowService.java:22-29` does it correctly. Add a case next to T-24.
- **A decimal in a text field is accepted** (`"stepId": 1.5`). `api/JacksonConfig.java:19` is untested.
- **A boolean in a text field is accepted** (`"stepId": true`). `api/JacksonConfig.java:20` is untested. Both belong in T-28 (`api/StrictJsonTest.java:33-45`).

### Nit

**5.** `api/StrictJsonTest.java:21` says each case changes exactly one thing. `replace` at line 52 changes every match, so the `priority` cases change both steps.

**6.** `api/WorkflowApiTest.java:78` is named "three different problems", but the request has five.

**7.** `api/MalformedRequestTest.java:19` says no real POST endpoint exists. One does now. The test-only controller is still useful, but the comment needs a new reason.

**8.** `api/MalformedRequestTest.java:35` and `:48` repeat the message text, although `GlobalErrorHandler.MALFORMED_REQUEST_MESSAGE` is visible to the test. Keeping the literal is fine if it is meant to pin the API text.

**9.** `domain/DefinitionValidator.java:113` and `:117` build two sets of the same dependencies. The limit must be reported before the entries, so a first pass is needed, but a short comment would explain it. The cost is still linear (NFR-8).

## Test-plan coverage
Every row has a test that checks the real outcome. The validator tests compare the exact codes and `field` paths, in order.

| Row | Test | Notes |
|---|---|---|
| T-09 | `ArchitectureTest` (`T09_only_the_validator_creates_definitions`) | Fails on a deliberate violation |
| T-10 | `WorkflowApiTest.java:34-55` | Strict body comparison and `Location` |
| T-11 to T-13 | `DefinitionValidatorTest.java:38-69` | |
| T-14 | `DefinitionValidatorTest.java:71-78`, `:185-190` | |
| T-15 | `DefinitionValidatorTest.java:80-86` | |
| T-16 | `DefinitionValidatorTest.java:88-93`, `WorkflowApiTest.java:57-75` | Also checks that nothing is stored |
| T-17, T-18 | `DefinitionValidatorTest.java:127-166` | |
| T-19 | `DefinitionValidatorTest.java:192-207` | |
| T-20 | `DefinitionValidatorTest.java:220-234`, `WorkflowApiTest.java:77-104` | See nit 6 |
| T-21 | `DefinitionValidatorTest.java:168-175` | |
| T-22 | `DefinitionValidatorTest.java:95-102` | |
| T-23 | `DefinitionValidatorTest.java:238-332` | Both sides of every limit |
| T-24 | `WorkflowApiTest.java:106-118` | Also checks that the first definition is kept |
| T-25 | `ConcurrentRegistrationTest.java:33-44` | Also checks that the winner is the one stored |
| T-26 | `DefinitionValidatorTest.java:209-216` | |
| T-27 | `DefinitionValidatorTest.java:106-123` | Blank values are covered by T-11 and T-13 |
| T-28 | `StrictJsonTest.java:32-61` | All listed cases covered. Gaps beyond the row are in findings 2 and 4 |
| T-29 | `WorkflowApiTest.java:120-134` | |

## Checked, no problem found
- **Validation:** codes, order, `field` paths, the cap of 100 and the message rules match spec §4.1, D-031, D-040 and D-046. `CycleDetector` is a correct Kahn's algorithm, and validation is O(steps + dependencies).
- **Registration race:** `putIfAbsent` makes it atomic (`persistence/InMemoryWorkflowDefinitionRepository.java:18-20`).
- **Invariants I-1 to I-8 and the run lock (D-003):** not applicable yet, because there is no `Run`. For I-9, definitions are deeply immutable, so a run can safely keep one as its snapshot.
- **Design rules:** no Spring in `domain`, no logic in the controller, and the repository is the only interface.
- **Decision log:** for existing entries, only the status of D-021 and D-026 changed. All docs named by the new decisions agree with the code, apart from D-027 (finding 1) and D-030 (finding 2).
- **Scope:** nothing from a later slice was built. The body size limit (NFR-7) is correctly left to slice 06.
