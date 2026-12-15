package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.application.DispatchedStep;

/** One element of the response to a claim from any run (spec §2.8). */
record DispatchedStepResponse(String runId, String stepId, int attemptNumber) {

    static DispatchedStepResponse from(DispatchedStep step) {
        return new DispatchedStepResponse(step.runId(), step.stepId(), step.attemptNumber());
    }
}
