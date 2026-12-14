package com.kjhaveri.scheduler.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Body of {@code POST /workflows/{workflowName}/runs} (spec §2.2). Unknown fields are ignored, because
 * the exercise's example also sends {@code workflowName} here (D-038). The URL decides the workflow.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record StartRunRequest(String requestId) {
}
