package com.kjhaveri.scheduler.domain;

import java.util.List;

/**
 * One step as the client sent it, not yet validated (D-034).
 * Any field, and any entry in {@code dependencies}, may be {@code null}.
 */
public record StepDefinitionDraft(String stepId, Integer priority, Integer maxAttempts, List<String> dependencies) {
}
