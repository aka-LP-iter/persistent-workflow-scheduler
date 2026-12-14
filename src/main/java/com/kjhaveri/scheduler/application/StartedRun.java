package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.RunStatus;

/**
 * The outcome of starting a run.
 *
 * @param created {@code false} if the same request had already started this run (D-006)
 */
public record StartedRun(String runId, String workflowName, RunStatus runStatus, boolean created) {
}
