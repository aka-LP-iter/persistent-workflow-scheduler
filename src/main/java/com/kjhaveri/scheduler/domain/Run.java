package com.kjhaveri.scheduler.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * One execution of a workflow definition, and the only way to reach its step states.
 * Not thread-safe: callers hold the run's lock (D-003, D-051).
 */
public final class Run {

    private final String runId;
    private final String requestId;
    /** The run's snapshot. Immutable, so it needs no copy. */
    private final WorkflowDefinition definition;
    /** Sorted by stepId, the order the summary needs. */
    private final Map<String, StepState> stepStates = new TreeMap<>();
    /** The runnable steps: pending with no unmet dependencies (I-10), in claim order (D-054). */
    private final NavigableSet<StepDefinition> readySet = new TreeSet<>(ClaimOrder.INSTANCE);
    /** Reverse dependency map: stepId → the stepIds that depend on it, in definition order (design §2). */
    private final Map<String, List<String>> dependentsByStepId;
    /** Goes up by 1 once per call that changes the run (D-060). */
    private long version;

    /** Starts with every step pending, and the steps with no dependencies ready (D-054). */
    public Run(String runId, String requestId, WorkflowDefinition definition) {
        this.runId = runId;
        this.requestId = requestId;
        this.definition = definition;
        Map<String, List<String>> dependents = new HashMap<>();
        for (StepDefinition step : definition.steps()) {
            StepState state = new StepState(step);
            stepStates.put(step.stepId(), state);
            if (state.unmetDependencies() == 0) {
                readySet.add(step);
            }
            dependents.putIfAbsent(step.stepId(), new ArrayList<>());
            for (String dependency : step.dependencies()) {
                dependents.computeIfAbsent(dependency, id -> new ArrayList<>()).add(step.stepId());
            }
        }
        dependents.replaceAll((stepId, ids) -> List.copyOf(ids));
        this.dependentsByStepId = Collections.unmodifiableMap(dependents);
    }

    /** @throws DomainException with {@link ErrorCode#INVALID_MAX_COUNT} if missing or below 1; no upper limit (R-5, D-039) */
    public static void checkMaxCount(Integer maxCount) {
        if (maxCount == null || maxCount < 1) {
            throw new DomainException(ErrorCode.INVALID_MAX_COUNT, "maxCount must be at least 1");
        }
    }

    /** @throws DomainException with {@link ErrorCode#INVALID_ATTEMPT_NUMBER} if missing or below 1 (spec §2.4) */
    public static void checkAttemptNumber(Integer attemptNumber) {
        if (attemptNumber == null || attemptNumber < 1) {
            throw new DomainException(ErrorCode.INVALID_ATTEMPT_NUMBER, "attemptNumber must be at least 1");
        }
    }

    /**
     * Claims up to {@code maxCount} runnable steps in claim order and applies T1 to each (spec §2.3).
     * Checks its input before changing anything, so it applies everything or nothing (state-machine §5).
     *
     * @return unmodifiable, in claim order; empty when nothing is runnable, also on a finished run (D-007)
     */
    public List<ClaimedStep> claim(String workerId, int maxCount) {
        IdRules.checkWorkerId(workerId);
        checkMaxCount(maxCount);

        List<ClaimedStep> claimed = new ArrayList<>();
        while (claimed.size() < maxCount && !readySet.isEmpty()) {
            String stepId = readySet.pollFirst().stepId();
            int attemptNumber = stepStates.get(stepId).claim(workerId);
            claimed.add(new ClaimedStep(stepId, attemptNumber));
        }
        if (!claimed.isEmpty()) {
            version++;
        }
        return Collections.unmodifiableList(claimed);
    }

    /**
     * Records the result of the attempt a worker claimed (spec §2.4): T2, T3, or T4 with its T5 cascade
     * (state-machine §2).
     * Runs the input checks, D-017 checks 3 to 6, and the guards of every step it will change (T2 dependents,
     * the T5 cascade) before changing anything, so it applies everything or nothing (state-machine §5).
     */
    public CompletionOutcome complete(String stepId, String workerId, int attemptNumber, CompletionResult result) {
        IdRules.checkWorkerId(workerId);
        checkAttemptNumber(attemptNumber);
        Objects.requireNonNull(result, "result");

        StepState state = stepStates.get(stepId);
        if (state == null) {
            throw new DomainException(ErrorCode.STEP_NOT_FOUND, "No step has this id in the run");
        }
        if (state.status() != StepStatus.IN_PROGRESS) {
            throw new DomainException(ErrorCode.STEP_NOT_IN_PROGRESS, "The step is not in progress");
        }
        if (!workerId.equals(state.lastWorkerId())) {
            throw new DomainException(ErrorCode.WORKER_MISMATCH, "The step was claimed by another worker");
        }
        if (attemptNumber != state.attemptCount()) {
            throw new DomainException(ErrorCode.ATTEMPT_MISMATCH, "attemptNumber is not the step's current attempt");
        }

        List<String> blockedStepIds = List.of();
        if (result == CompletionResult.SUCCESS) {
            List<StepState> dependents = dependentsByStepId.get(stepId).stream().map(stepStates::get).toList();
            // Guards first, so a broken one throws before anything changes (state-machine §5).
            dependents.forEach(StepState::checkCanCountDependencySucceeded);
            state.succeed();
            for (StepState dependent : dependents) {
                // A blocked dependent keeps its count (I-11) but is never ready.
                if (dependent.dependencySucceeded() == 0 && dependent.status() == StepStatus.PENDING) {
                    readySet.add(dependent.definition());
                }
            }
        } else if (state.hasAttemptsLeft()) {
            state.retry();
            readySet.add(state.definition());
        } else {
            // The walk only reads and checks, so a broken guard throws before anything changes (state-machine §5).
            List<StepState> toBlock = dependentsToBlock(stepId);
            state.fail();
            toBlock.forEach(StepState::block);
            blockedStepIds = toBlock.stream().map(dependent -> dependent.definition().stepId()).toList();
        }
        version++;
        return new CompletionOutcome(stepId, state.status(), state.attemptCount(), status(), blockedStepIds);
    }

    /** Whether a claim would return anything (D-054). */
    public boolean hasRunnableSteps() {
        return !readySet.isEmpty();
    }

    /** Starts at 0 (D-002, D-060). */
    public long version() {
        return version;
    }

    public String runId() {
        return runId;
    }

    public String requestId() {
        return requestId;
    }

    public String workflowName() {
        return definition.workflowName();
    }

    /**
     * Derived from the step statuses on every read, never stored (state-machine §3, R-7, D-004):
     * all succeeded → succeeded; else none pending or in_progress → failed; else running.
     */
    public RunStatus status() {
        boolean allSucceeded = true;
        for (StepState state : stepStates.values()) {
            StepStatus status = state.status();
            if (status == StepStatus.PENDING || status == StepStatus.IN_PROGRESS) {
                return RunStatus.RUNNING;
            }
            allSucceeded &= status == StepStatus.SUCCEEDED;
        }
        return allSucceeded ? RunStatus.SUCCEEDED : RunStatus.FAILED;
    }

    public RunSummary summary() {
        List<RunSummary.Step> steps = stepStates.entrySet().stream()
                .map(entry -> summaryOf(entry.getKey(), entry.getValue()))
                .toList();
        return new RunSummary(runId, workflowName(), status(), steps);
    }

    /**
     * T5, read only: every pending step that depends on {@code failedStepId}, directly or transitively (R-2, D-016),
     * breadth first. A step already blocked was blocked with its dependents by an earlier failure, so the walk
     * stops there. Any other status is impossible: an in_progress or finished step's dependencies all succeeded.
     * Checks each step's T5 guard, and that it is not ready (D-054), without changing anything.
     *
     * @return the steps to block, in walk order, each once
     */
    private List<StepState> dependentsToBlock(String failedStepId) {
        Set<StepState> toBlock = new LinkedHashSet<>();
        Deque<String> toVisit = new ArrayDeque<>(dependentsByStepId.get(failedStepId));
        while (!toVisit.isEmpty()) {
            String dependentId = toVisit.poll();
            StepState dependent = stepStates.get(dependentId);
            if (dependent.status() == StepStatus.BLOCKED || toBlock.contains(dependent)) {
                continue;
            }
            // Asserted, not handled (D-054): a dependent of an unsucceeded step has an unmet dependency.
            if (readySet.contains(dependent.definition())) {
                throw new IllegalStateException("Step " + dependentId + " is ready but depends on a failed step");
            }
            dependent.checkCanBlock();
            toBlock.add(dependent);
            toVisit.addAll(dependentsByStepId.get(dependentId));
        }
        return List.copyOf(toBlock);
    }

    /** For tests in this package: the ready set's step ids, in claim order. */
    List<String> readyStepIds() {
        return readySet.stream().map(StepDefinition::stepId).toList();
    }

    /** For tests in this package. */
    int unmetDependencies(String stepId) {
        return stepStates.get(stepId).unmetDependencies();
    }

    /** For tests in this package, to build states the public methods rule out. */
    StepState stepState(String stepId) {
        return stepStates.get(stepId);
    }

    private static RunSummary.Step summaryOf(String stepId, StepState state) {
        return new RunSummary.Step(stepId, state.status(), state.attemptCount(), state.lastWorkerId());
    }
}
