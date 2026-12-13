package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.StepDefinition;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;

import java.util.List;

/** A stored workflow definition, as returned by {@code POST /workflows} and {@code GET /workflows/{workflowName}}. */
record WorkflowResponse(String workflowName, List<Step> steps) {

    record Step(String stepId, int priority, int maxAttempts, List<String> dependencies) {

        private static Step from(StepDefinition step) {
            return new Step(step.stepId(), step.priority(), step.maxAttempts(), List.copyOf(step.dependencies()));
        }
    }

    static WorkflowResponse from(WorkflowDefinition definition) {
        return new WorkflowResponse(
                definition.workflowName(),
                definition.steps().stream().map(Step::from).toList());
    }
}
