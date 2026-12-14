package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.application.RunService;
import com.kjhaveri.scheduler.application.StartedRun;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/** Start runs and read their summary (spec §2.2, §2.5). */
@RestController
class RunController {

    private final RunService runService;

    RunController(RunService runService) {
        this.runService = runService;
    }

    /** 201 with a Location for a new run, 200 without one for a repeated request (D-050). */
    @PostMapping("/workflows/{workflowName}/runs")
    ResponseEntity<StartRunResponse> start(@PathVariable String workflowName, @RequestBody StartRunRequest request) {
        StartedRun run = runService.startRun(workflowName, request.requestId());
        ResponseEntity.BodyBuilder response = run.created()
                ? ResponseEntity.created(URI.create("/runs/" + run.runId()))
                : ResponseEntity.ok();
        return response.body(StartRunResponse.from(run));
    }

    @GetMapping("/runs/{runId}")
    RunSummaryResponse getSummary(@PathVariable String runId) {
        return RunSummaryResponse.from(runService.getSummary(runId));
    }
}
