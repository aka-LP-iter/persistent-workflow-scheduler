package com.kjhaveri.scheduler.domain;

/** The status of a whole run (state-machine.md). */
public enum RunStatus {
    RUNNING,
    SUCCEEDED,
    FAILED
}
