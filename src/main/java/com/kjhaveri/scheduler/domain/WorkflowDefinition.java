package com.kjhaveri.scheduler.domain;

import java.util.List;

/**
 * A valid workflow definition. Only {@link DefinitionValidator} creates it (D-042).
 *
 * @param steps unmodifiable, in request order
 */
public record WorkflowDefinition(String workflowName, List<StepDefinition> steps) {

    public WorkflowDefinition {
        steps = List.copyOf(steps);
    }
}
