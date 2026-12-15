package com.kjhaveri.scheduler.domain;

import java.util.Locale;

/**
 * The live state of one step in one run. Never leaves its {@link Run}.
 * Each transition method guards its own status; {@link Run} never asks for a wrong one (design §2).
 */
final class StepState {

    private final StepDefinition definition;
    private StepStatus status = StepStatus.PENDING;
    private int attemptCount;
    private String lastWorkerId;
    /** How many of the step's distinct dependencies have not succeeded (D-054, I-11). */
    private int unmetDependencies;

    StepState(StepDefinition definition) {
        // The definition's dependencies are already distinct (D-014).
        this(definition, StepStatus.PENDING, 0, null, definition.dependencies().size());
    }

    /** A stored state (D-072). {@link Run#restore} checks it against the invariants first; this does not. */
    StepState(StepDefinition definition, StepStatus status, int attemptCount, String lastWorkerId,
              int unmetDependencies) {
        this.definition = definition;
        this.status = status;
        this.attemptCount = attemptCount;
        this.lastWorkerId = lastWorkerId;
        this.unmetDependencies = unmetDependencies;
    }

    StepDefinition definition() {
        return definition;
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

    /** Whether a failed attempt can be retried: {@code attemptCount < maxAttempts} (R-4). */
    boolean hasAttemptsLeft() {
        return attemptCount < definition.maxAttempts();
    }

    /**
     * T1: pending → in_progress. Counts the attempt and keeps the worker (D-011, D-012).
     *
     * @return the number of the attempt this claim starts
     * @throws IllegalStateException if the step is not pending; the run never asks for that
     */
    int claim(String workerId) {
        requireStatus(StepStatus.PENDING, "be claimed");
        status = StepStatus.IN_PROGRESS;
        attemptCount += 1;
        lastWorkerId = workerId;
        return attemptCount;
    }

    /** T2: in_progress → succeeded. */
    void succeed() {
        requireStatus(StepStatus.IN_PROGRESS, "succeed");
        status = StepStatus.SUCCEEDED;
    }

    /** T3: in_progress → pending, when attempts are left (keeps I-3). {@code attemptCount} and worker stay. */
    void retry() {
        requireStatus(StepStatus.IN_PROGRESS, "be retried");
        if (!hasAttemptsLeft()) {
            throw new IllegalStateException("A step with no attempts left cannot be retried");
        }
        status = StepStatus.PENDING;
    }

    /** T4: in_progress → failed, on the last attempt. */
    void fail() {
        requireStatus(StepStatus.IN_PROGRESS, "fail");
        if (hasAttemptsLeft()) {
            throw new IllegalStateException("A step with attempts left must be retried, not failed");
        }
        status = StepStatus.FAILED;
    }

    /** T5: pending → blocked, because a dependency failed or was blocked. Never claimed, so no attempt or worker (I-6). */
    void block() {
        checkCanBlock();
        status = StepStatus.BLOCKED;
    }

    /** The guard of {@link #block()}, without the change, so {@link Run} can check a whole cascade first. */
    void checkCanBlock() {
        requireStatus(StepStatus.PENDING, "be blocked");
    }

    /**
     * One of this step's dependencies succeeded (D-054). The step is pending, or blocked when another of its
     * dependencies failed while this one was in progress; the count is kept in both cases (I-11).
     *
     * @return the new number of unmet dependencies
     */
    int dependencySucceeded() {
        checkCanCountDependencySucceeded();
        unmetDependencies -= 1;
        return unmetDependencies;
    }

    /** The guard of {@link #dependencySucceeded()}, without the change, so {@link Run} can check every dependent first. */
    void checkCanCountDependencySucceeded() {
        if (status != StepStatus.PENDING && status != StepStatus.BLOCKED) {
            throw new IllegalStateException("A step must be pending or blocked to count a dependency as succeeded, "
                    + "this one is " + nameOf(status));
        }
        if (unmetDependencies == 0) {
            throw new IllegalStateException("A step with no unmet dependencies cannot have one succeed");
        }
    }

    /** Message such as "A step must be pending to be claimed, this one is in_progress". */
    private void requireStatus(StepStatus required, String action) {
        if (status != required) {
            throw new IllegalStateException(
                    "A step must be " + nameOf(required) + " to " + action + ", this one is " + nameOf(status));
        }
    }

    private static String nameOf(StepStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }
}
