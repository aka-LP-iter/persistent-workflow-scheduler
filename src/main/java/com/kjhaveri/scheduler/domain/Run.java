package com.kjhaveri.scheduler.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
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
    /** Goes up by 1 once per call that changes the run (D-060). */
    private long version;

    /** Starts with every step pending, and the steps with no dependencies ready (D-054). */
    public Run(String runId, String requestId, WorkflowDefinition definition) {
        this.runId = runId;
        this.requestId = requestId;
        this.definition = definition;
        for (StepDefinition step : definition.steps()) {
            // The definition's dependencies are already distinct (D-014).
            int unmetDependencies = step.dependencies().size();
            stepStates.put(step.stepId(), new StepState(unmetDependencies));
            if (unmetDependencies == 0) {
                readySet.add(step);
            }
        }
    }

    /** @throws DomainException with {@link ErrorCode#INVALID_MAX_COUNT} if missing or below 1; no upper limit (R-5, D-039) */
    public static void checkMaxCount(Integer maxCount) {
        if (maxCount == null || maxCount < 1) {
            throw new DomainException(ErrorCode.INVALID_MAX_COUNT, "maxCount must be at least 1");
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

    /** Always running for now; slice 05 derives it from the step states. */
    public RunStatus status() {
        return RunStatus.RUNNING;
    }

    public RunSummary summary() {
        List<RunSummary.Step> steps = stepStates.entrySet().stream()
                .map(entry -> summaryOf(entry.getKey(), entry.getValue()))
                .toList();
        return new RunSummary(runId, workflowName(), status(), steps);
    }

    /** For tests in this package: the ready set's step ids, in claim order. */
    List<String> readyStepIds() {
        return readySet.stream().map(StepDefinition::stepId).toList();
    }

    /** For tests in this package. */
    int unmetDependencies(String stepId) {
        return stepStates.get(stepId).unmetDependencies();
    }

    private static RunSummary.Step summaryOf(String stepId, StepState state) {
        return new RunSummary.Step(stepId, state.status(), state.attemptCount(), state.lastWorkerId());
    }
}
