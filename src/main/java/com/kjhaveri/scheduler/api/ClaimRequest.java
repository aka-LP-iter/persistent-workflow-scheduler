package com.kjhaveri.scheduler.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Body of {@code POST /runs/{runId}/claims} (spec §2.3). Unknown fields are ignored, because the exercise's
 * input also has {@code runId} (D-038); the URL decides the run. {@code maxCount} is an {@code Integer}, so a
 * missing or null value reaches the service and becomes {@code INVALID_MAX_COUNT}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record ClaimRequest(String workerId, Integer maxCount) {
}
