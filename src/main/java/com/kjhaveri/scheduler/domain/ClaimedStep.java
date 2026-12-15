package com.kjhaveri.scheduler.domain;

/** One step handed to a worker by a claim, with the attempt it starts (D-011). */
public record ClaimedStep(String stepId, int attemptNumber) {
}
