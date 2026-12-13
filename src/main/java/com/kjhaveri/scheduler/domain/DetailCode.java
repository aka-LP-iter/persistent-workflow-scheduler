package com.kjhaveri.scheduler.domain;

/**
 * Codes for one problem inside an error's {@code details} (spec §4.1).
 * They never appear as a top-level error code, so they have no HTTP status;
 * top-level codes live in {@link ErrorCode}.
 */
public enum DetailCode {
    WORKFLOW_NAME_REQUIRED,
    INVALID_CHARACTER,
    EMPTY_STEPS,
    STEP_ID_REQUIRED,
    DUPLICATE_STEP_ID,
    INVALID_MAX_ATTEMPTS,
    PRIORITY_REQUIRED,
    UNKNOWN_DEPENDENCY,
    SELF_DEPENDENCY,
    DEPENDENCY_CYCLE,
    LIMIT_EXCEEDED
}
