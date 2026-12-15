package com.kjhaveri.scheduler.domain;

import java.util.List;

/**
 * The state after an accepted completion (D-023).
 *
 * @param blockedStepIds the steps this completion blocked (T5), in walk order; empty unless it was a final
 *                       failure with pending dependents. Only for the service's log lines (NFR-14); not in the
 *                       response body.
 */
public record CompletionOutcome(
        String stepId, StepStatus stepStatus, int attemptCount, RunStatus runStatus, List<String> blockedStepIds) {

    public CompletionOutcome {
        blockedStepIds = List.copyOf(blockedStepIds);
    }
}
