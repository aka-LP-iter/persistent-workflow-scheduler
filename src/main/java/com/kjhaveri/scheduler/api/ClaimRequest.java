package com.kjhaveri.scheduler.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Body of {@code POST /runs/{runId}/claims} (spec §2.3) and of {@code POST /claims} (spec §2.8). Unknown fields
 * are ignored, because the exercise's input also has {@code runId} (D-038): for the first the URL decides the run,
 * for the second a {@code runId} in the body is ignored. {@code maxCount} is an {@code Integer}, so a missing or
 * null value reaches the service and becomes {@code INVALID_MAX_COUNT}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record ClaimRequest(String workerId, Integer maxCount) {
}
