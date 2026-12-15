package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.ClaimedStep;

/** One element of the claim response (spec §2.3). */
record ClaimedStepResponse(String stepId, int attemptNumber) {

    static ClaimedStepResponse from(ClaimedStep step) {
        return new ClaimedStepResponse(step.stepId(), step.attemptNumber());
    }
}
