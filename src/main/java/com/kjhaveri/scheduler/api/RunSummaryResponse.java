package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.RunSummary;

import java.util.List;

/** The state of a run, as returned by {@code GET /runs/{runId}} (spec §2.5). */
record RunSummaryResponse(String runId, String workflowName, String runStatus, List<Step> steps) {

    /** @param lastWorkerId written as {@code null}, not left out, until the step is first claimed */
    record Step(String stepId, String status, int attemptCount, String lastWorkerId) {

        private static Step from(RunSummary.Step step) {
            return new Step(step.stepId(), StatusNames.of(step.status()), step.attemptCount(), step.lastWorkerId());
        }
    }

    static RunSummaryResponse from(RunSummary summary) {
        return new RunSummaryResponse(
                summary.runId(),
                summary.workflowName(),
                StatusNames.of(summary.runStatus()),
                summary.steps().stream().map(Step::from).toList());
    }
}
