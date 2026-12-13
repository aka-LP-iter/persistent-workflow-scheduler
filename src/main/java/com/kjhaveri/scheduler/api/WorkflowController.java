package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.application.WorkflowService;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

/** Register and read workflow definitions (spec §2.1, §2.7). */
@RestController
class WorkflowController {

    private static final String WORKFLOW_PATH = "/workflows/{workflowName}";

    private final WorkflowService workflowService;

    WorkflowController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @PostMapping("/workflows")
    ResponseEntity<WorkflowResponse> register(@RequestBody RegisterWorkflowRequest request) {
        WorkflowDefinition definition = workflowService.register(request.toDraft());
        return ResponseEntity.created(locationOf(definition)).body(WorkflowResponse.from(definition));
    }

    @GetMapping(WORKFLOW_PATH)
    WorkflowResponse get(@PathVariable String workflowName) {
        return WorkflowResponse.from(workflowService.getWorkflow(workflowName));
    }

    private static URI locationOf(WorkflowDefinition definition) {
        return UriComponentsBuilder.fromPath(WORKFLOW_PATH)
                .encode()
                .buildAndExpand(definition.workflowName())
                .toUri();
    }
}
