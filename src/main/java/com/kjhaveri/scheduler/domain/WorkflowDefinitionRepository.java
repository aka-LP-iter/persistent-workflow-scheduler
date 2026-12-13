package com.kjhaveri.scheduler.domain;

import java.util.Optional;

/** Port for storing workflow definitions. Implementations must be thread-safe. */
public interface WorkflowDefinitionRepository {

    /**
     * Atomically stores the definition unless its name is already taken.
     *
     * @return {@code false} if a definition with this name exists; it is left unchanged
     */
    boolean saveIfAbsent(WorkflowDefinition definition);

    Optional<WorkflowDefinition> findByName(String workflowName);
}
