package com.kjhaveri.scheduler.persistence;

import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Keeps definitions in memory; they are lost on restart (D-002). */
@Repository
public class InMemoryWorkflowDefinitionRepository implements WorkflowDefinitionRepository {

    private final ConcurrentMap<String, WorkflowDefinition> definitionsByName = new ConcurrentHashMap<>();

    @Override
    public boolean saveIfAbsent(WorkflowDefinition definition) {
        return definitionsByName.putIfAbsent(definition.workflowName(), definition) == null;
    }

    @Override
    public Optional<WorkflowDefinition> findByName(String workflowName) {
        return Optional.ofNullable(definitionsByName.get(workflowName));
    }
}
