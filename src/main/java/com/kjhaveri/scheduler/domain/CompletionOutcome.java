package com.kjhaveri.scheduler.domain;

/** The state after an accepted completion (D-023). */
public record CompletionOutcome(String stepId, StepStatus stepStatus, int attemptCount, RunStatus runStatus) {
}
