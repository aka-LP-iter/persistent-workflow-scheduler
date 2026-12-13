package com.kjhaveri.scheduler.domain;

import java.util.List;

/**
 * A workflow definition as the client sent it, not yet validated (D-034).
 * Any field, and any element of {@code steps}, may be {@code null}.
 * {@link DefinitionValidator} turns a valid draft into a {@link WorkflowDefinition}.
 */
public record WorkflowDefinitionDraft(String workflowName, List<StepDefinitionDraft> steps) {
}
