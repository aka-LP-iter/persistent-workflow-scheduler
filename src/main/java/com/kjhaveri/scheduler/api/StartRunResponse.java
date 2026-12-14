package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.application.StartedRun;

/** A started run, as returned by {@code POST /workflows/{workflowName}/runs} (spec §2.2). */
record StartRunResponse(String runId, String workflowName, String runStatus) {

    static StartRunResponse from(StartedRun run) {
        return new StartRunResponse(run.runId(), run.workflowName(), StatusNames.of(run.runStatus()));
    }
}
