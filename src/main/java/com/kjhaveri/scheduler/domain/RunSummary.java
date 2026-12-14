package com.kjhaveri.scheduler.domain;

import java.util.List;

/**
 * The state of a run at one moment. It does not change when the run does.
 *
 * @param steps unmodifiable, sorted by {@code stepId}
 */
public record RunSummary(String runId, String workflowName, RunStatus runStatus, List<Step> steps) {

    public RunSummary {
        steps = List.copyOf(steps);
    }

    /** @param lastWorkerId {@code null} until the step is first claimed */
    public record Step(String stepId, StepStatus status, int attemptCount, String lastWorkerId) {
    }
}
