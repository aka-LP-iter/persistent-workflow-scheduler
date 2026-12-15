package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;

/** One step handed to a worker by a claim from any run (spec §2.8), with the run it belongs to. */
public record DispatchedStep(String runId, String stepId, int attemptNumber) {

    static DispatchedStep of(String runId, ClaimedStep step) {
        return new DispatchedStep(runId, step.stepId(), step.attemptNumber());
    }
}
