# AGENTS.md: Rules for coding agents on this repo

## What this project is
A persistent workflow scheduler, built as a take-home exercise. It stores workflow definitions (DAGs of steps), starts runs, lets workers claim runnable steps, records step results with retries, and reports run summaries. It is a Spring Boot HTTP service with in-memory storage behind repository interfaces.

Reviewers score: correctness, maintainable design, state transitions and edge cases, readable code and tests, and how the design would evolve in production.

## Read before doing anything (in this order)
1. This file.
2. `docs/assessment.md`: the original exercise, the master set of requirements (D-053).
3. `docs/STATUS.md`: current state and which slice is next.
4. `docs/decisions.md`: **Active** entries only. Ignore superseded ones.
5. The previous slice's `docs/features/<NN-name>/handoff.md` (if any).
6. Only the sections of `docs/spec.md`, `docs/state-machine.md`, `docs/design.md` and `docs/test-plan.md` that `docs/slices.md` lists for the current slice.

Do not read older slices' research or plan files unless STATUS.md tells you to.

**The assessment is the master set of requirements.** Every other doc may add detail where it is silent, but must never contradict it. If a doc or a planned change contradicts `docs/assessment.md`, stop and ask the human. Never change the assessment's wording.

**The code is the final truth about what is built.** If a doc and the code disagree, stop and report the conflict. Do not pick one silently.

## Source-of-truth docs
| File | Holds |
|---|---|
| `docs/assessment.md` | The original exercise, word for word. Outranks every other doc (D-053) |
| `docs/spec.md` | Operations, API contracts, error codes, rules, non-functional requirements |
| `docs/state-machine.md` | Step and run states, transitions, invariants |
| `docs/design.md` | Architecture, packages, concurrency, production evolution |
| `docs/test-plan.md` | Every rule mapped to a test ID |
| `docs/decisions.md` | Every decision, with status and the docs it affects |
| `docs/tradeoffs.md` | For every active decision: what it gives up and how it scales in production |
| `docs/slices.md` | The build plan: scope of each slice |

Behaviour changes only through a new decision entry. When a decision changes, update every doc it lists under **Affects** in the same commit.

## Stack and commands
- Java 21, Spring Boot (version pinned in slice 0, recorded in STATUS.md), Maven wrapper.
- Build and run all tests: `./mvnw test`
- Run the service: `./mvnw spring-boot:run`
- Run one test class: `./mvnw test -Dtest=ClassName`

Run `./mvnw test` after every implementation phase. Never leave the build red at the end of a phase.

## Package layout
Base package: `com.kjhaveri.scheduler`
```
domain/        Pure logic. Records, the Run aggregate, validation, state transitions. NO Spring imports.
application/   One service per use case group. Owns locking and repository calls. Thin.
persistence/   Repository interfaces live in domain/ (ports); in-memory implementations live here.
api/           Controllers, request/response DTOs, GlobalErrorHandler. No business logic.
```
An ArchUnit test enforces: `domain` depends on nothing outside `java.*`, and `api` never calls `persistence` directly.

## Design rules
- **Run is the aggregate.** Every change to a run happens as load → apply domain method → save, inside the run's lock. Never mutate step state outside a `Run` method.
- **Domain methods are pure and deterministic.** No clocks, no randomness, no I/O in `domain`.
- **Single responsibility:** validation, scheduling (claim selection) and state transitions are separate classes or methods with one reason to change.
- **Dependency inversion:** application services depend on repository interfaces, not implementations.
- **Each platform owns its data (D-056).** Workflow, Run and Dispatch each have one application service, and only that service uses its store. Another platform reads or changes that data only by calling the service. Calls go Dispatch → Run → Workflow, never back.
- **YAGNI:** no interface with a single implementation unless it is a real boundary (repositories are). No factories, builders or generic frameworks unless the plan calls for them.
- Use the glossary terms from `docs/spec.md` in class, method and variable names.
- Errors are domain exceptions carrying an `ErrorCode`. `GlobalErrorHandler` maps codes to HTTP status. Never return error details as plain strings from controllers.
- Immutable value types as Java records. Collections returned from the domain are unmodifiable.

## Testing rules
- Write the tests first for each phase, then the code.
- Every test-plan row in your slice needs at least one test, named after the test ID in a comment or display name (`@DisplayName("T-21 claim orders by priority desc then stepId asc")`).
- Domain logic: plain JUnit 5 unit tests, no Spring context.
- API: `@WebMvcTest` or MockMvc tests for status codes and response bodies.
- Concurrency tests use real threads with a `CountDownLatch` start gate, and must be reliable (run them 3 times before declaring done).
- Use AssertJ for assertions.

## Workflow: one slice at a time, fresh context per phase
Each slice runs as: **research → plan → implement → review → close**, each in a fresh session, using the slash commands in `.claude/commands/`:
- `/research-slice <NN-name>` → writes `docs/features/<NN-name>/research.md`. Read only. No code.
- `/plan-slice <NN-name>` → writes `plan.md`. No code.
- `/implement-slice <NN-name>` → code + tests, tracks `progress.md`.
- `/review-slice <NN-name>` → reviews the diff against spec, state machine and test plan.
- `/close-slice <NN-name>` → writes `handoff.md`, updates `STATUS.md` and `decisions.md`, opens the pull request, and after your approval merges and tags.

Rules:
- Stay inside the current slice's scope as defined in `docs/slices.md`. If something outside scope is needed, write it under "Open issues" and stop.
- If the plan turns out to be wrong during implementation, stop and report. Do not improvise a different design.
- If you make or change a decision, add a decision entry. Never edit an old entry; supersede it.

## Git and GitHub rules
**One branch and one pull request per slice. `main` only receives finished, green slices.**
- Branch name: `slice-NN-name` (e.g. `slice-03-claim`), created from an up-to-date `main` by `/research-slice`.
- Never commit directly to `main`.
- Commit at phase boundaries on the slice branch: research, plan, each implementation phase (green), review, close.
- Commit message style: `slice-NN: <what changed>`.
- Local git work (commit, branch, push) uses the `git` CLI. Pushing uses the `gh` login already set up on this Mac.
- GitHub work uses the **GitHub MCP server** (`github`): opening the pull request, adding review findings as comments, creating issues for deferred work, merging.
- Pull request: title `Slice NN: <name>`, body = the slice's `handoff.md`, plus a link to `review.md`.
- Merge only after the human approves, using a **merge commit** (not squash), so the phase-by-phase history stays visible. Then tag `slice-NN` on `main` and push the tag.
- Each item in a handoff's "Open issues" becomes a GitHub issue labelled `deferred`, with the slice that should pick it up.
- Never commit `.env`, tokens, or `.mcp.json`.

## Lessons learned
Add a line here when an agent repeats a mistake, so later slices avoid it.
- A domain method must check every guard it relies on, internal assertions included, before its first change. Slices 04 (S-2) and 05 (S-1) both had an "impossible" guard throw after a step had already changed, leaving a half-applied run.
