package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.DefinitionValidator;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionRepository;
import org.springframework.stereotype.Service;

/** Registers and reads workflow definitions. */
@Service
public class WorkflowService {

    private final WorkflowDefinitionRepository repository;
    private final DefinitionValidator validator = new DefinitionValidator();

    public WorkflowService(WorkflowDefinitionRepository repository) {
        this.repository = repository;
    }

    public WorkflowDefinition register(WorkflowDefinitionDraft draft) {
        WorkflowDefinition definition = validator.validate(draft);
        if (!repository.saveIfAbsent(definition)) {
            throw new DomainException(ErrorCode.WORKFLOW_ALREADY_EXISTS,
                    "Workflow '" + definition.workflowName() + "' already exists");
        }
        return definition;
    }

    public WorkflowDefinition getWorkflow(String workflowName) {
        // The name is unvalidated input, so the message does not repeat it (D-046).
        return repository.findByName(workflowName)
                .orElseThrow(() -> new DomainException(ErrorCode.WORKFLOW_NOT_FOUND, "No workflow has this name"));
    }
}
