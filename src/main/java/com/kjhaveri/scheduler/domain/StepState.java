package com.kjhaveri.scheduler.domain;

/** The live state of one step in one run. Never leaves its {@link Run}. */
final class StepState {

    private StepStatus status = StepStatus.PENDING;
    private int attemptCount;
    private String lastWorkerId;

    StepStatus status() {
        return status;
    }

    int attemptCount() {
        return attemptCount;
    }

    /** {@code null} until the step is first claimed. */
    String lastWorkerId() {
        return lastWorkerId;
    }
}
