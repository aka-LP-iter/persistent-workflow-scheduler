package com.kjhaveri.scheduler.domain;

import java.util.List;

/** Builds valid definitions for domain tests, through the validator like production code (D-042). */
final class TestWorkflows {

    static final int MAX_ATTEMPTS = 3;

    private TestWorkflows() {
    }

    static StepDefinitionDraft step(String stepId, int priority, String... dependencies) {
        return new StepDefinitionDraft(stepId, priority, MAX_ATTEMPTS, List.of(dependencies));
    }

    static StepDefinitionDraft stepWithAttempts(String stepId, int priority, int maxAttempts, String... dependencies) {
        return new StepDefinitionDraft(stepId, priority, maxAttempts, List.of(dependencies));
    }

    static WorkflowDefinition workflow(StepDefinitionDraft... steps) {
        return new DefinitionValidator().validate(new WorkflowDefinitionDraft("wf", List.of(steps)));
    }
}
