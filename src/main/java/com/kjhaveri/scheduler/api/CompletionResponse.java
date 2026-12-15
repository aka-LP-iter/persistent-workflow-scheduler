package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.CompletionOutcome;

/** The completion response: the state after the completion (spec §2.4, D-023). */
record CompletionResponse(String runId, String stepId, String stepStatus, int attemptCount, String runStatus) {

    static CompletionResponse from(String runId, CompletionOutcome outcome) {
        return new CompletionResponse(runId, outcome.stepId(), StatusNames.of(outcome.stepStatus()),
                outcome.attemptCount(), StatusNames.of(outcome.runStatus()));
    }
}
