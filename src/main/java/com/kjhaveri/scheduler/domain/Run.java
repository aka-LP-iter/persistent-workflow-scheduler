package com.kjhaveri.scheduler.domain;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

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

    /** Starts with every step pending. */
    public Run(String runId, String requestId, WorkflowDefinition definition) {
        this.runId = runId;
        this.requestId = requestId;
        this.definition = definition;
        for (StepDefinition step : definition.steps()) {
            stepStates.put(step.stepId(), new StepState());
        }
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

    private static RunSummary.Step summaryOf(String stepId, StepState state) {
        return new RunSummary.Step(stepId, state.status(), state.attemptCount(), state.lastWorkerId());
    }
}
