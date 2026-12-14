package com.kjhaveri.scheduler.domain;

/** The status of one step in a run (state-machine §1). */
public enum StepStatus {
    PENDING,
    IN_PROGRESS,
    SUCCEEDED,
    FAILED,
    BLOCKED
}
