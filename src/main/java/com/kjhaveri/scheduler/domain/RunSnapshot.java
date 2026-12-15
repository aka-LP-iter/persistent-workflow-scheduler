package com.kjhaveri.scheduler.domain;

import java.util.List;

/**
 * Everything a store keeps about a run, and all {@link Run#restore} needs to rebuild it (D-072). The ready set,
 * the unmet dependency counts and the run status are left out: they follow from the step statuses.
 *
 * @param definition the run's own copy of its definition (I-9)
 * @param version    {@link Run#version()}, so an adapter can use it for optimistic locking (D-060)
 * @param steps      unmodifiable, sorted by {@code stepId} when it comes from {@link Run#snapshot()}
 */
public record RunSnapshot(String runId, String requestId, WorkflowDefinition definition, long version,
                          List<Step> steps) {

    public RunSnapshot {
        steps = List.copyOf(steps);
    }

    /** @param lastWorkerId {@code null} until the step is first claimed */
    public record Step(String stepId, StepStatus status, int attemptCount, String lastWorkerId) {
    }
}
