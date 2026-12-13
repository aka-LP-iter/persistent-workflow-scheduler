package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;

import java.util.List;

/**
 * Body of {@code POST /workflows} (spec §2.1). Everything may be {@code null} here;
 * the domain validator reports what is missing.
 */
record RegisterWorkflowRequest(String workflowName, List<Step> steps) {

    record Step(String stepId, Integer priority, Integer maxAttempts, List<String> dependencies) {

        private StepDefinitionDraft toDraft() {
            return new StepDefinitionDraft(stepId, priority, maxAttempts, dependencies);
        }
    }

    WorkflowDefinitionDraft toDraft() {
        List<StepDefinitionDraft> stepDrafts = steps == null
                ? null
                : steps.stream().map(step -> step == null ? null : step.toDraft()).toList();
        return new WorkflowDefinitionDraft(workflowName, stepDrafts);
    }
}
