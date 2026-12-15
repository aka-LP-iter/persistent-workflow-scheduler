package com.kjhaveri.scheduler.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Body of {@code POST /runs/{runId}/steps/{stepId}/completions} (spec §2.4). Unknown fields are ignored, because the
 * exercise's input also has {@code runId} and {@code stepId} (D-038); the URL decides both. {@code attemptNumber} is an
 * {@code Integer} and {@code result} a {@code String}, so a missing value or an unknown result reaches the service and
 * gets its own code instead of {@code MALFORMED_REQUEST}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record CompleteRequest(String workerId, Integer attemptNumber, String result) {
}
