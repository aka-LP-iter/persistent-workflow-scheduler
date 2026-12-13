package com.kjhaveri.scheduler.domain;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * One valid step of a {@link WorkflowDefinition}. Only {@link DefinitionValidator} creates it (D-042).
 *
 * @param dependencies unmodifiable, in request order (D-034)
 */
public record StepDefinition(String stepId, int priority, int maxAttempts, Set<String> dependencies) {

    public StepDefinition {
        // Not Set.copyOf: it loses the order.
        dependencies = Collections.unmodifiableSet(new LinkedHashSet<>(dependencies));
    }
}
