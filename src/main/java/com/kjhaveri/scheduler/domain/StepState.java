package com.kjhaveri.scheduler.domain;

/** The live state of one step in one run. Never leaves its {@link Run}. */
final class StepState {

    private StepStatus status = StepStatus.PENDING;
    private int attemptCount;
    private String lastWorkerId;
    /** How many of the step's distinct dependencies have not succeeded (D-054, I-11). */
    private int unmetDependencies;

    StepState(int unmetDependencies) {
        this.unmetDependencies = unmetDependencies;
    }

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

    int unmetDependencies() {
        return unmetDependencies;
    }

    /**
     * T1: pending → in_progress. Counts the attempt and keeps the worker (D-011, D-012).
     *
     * @return the number of the attempt this claim starts
     * @throws IllegalStateException if the step is not pending; the run never asks for that
     */
    int claim(String workerId) {
        if (status != StepStatus.PENDING) {
            throw new IllegalStateException("Only a pending step can be claimed, this one is " + status);
        }
        status = StepStatus.IN_PROGRESS;
        attemptCount += 1;
        lastWorkerId = workerId;
        return attemptCount;
    }
}
