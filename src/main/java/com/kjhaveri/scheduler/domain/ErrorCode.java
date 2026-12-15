package com.kjhaveri.scheduler.domain;

/**
 * Top-level business error codes (spec §2.1, §4.2). Each slice adds the codes it needs.
 * Every code here must have an HTTP status in the api layer's table (GlobalErrorHandler).
 * Codes that only appear inside {@code details} belong in {@link DetailCode}; HTTP-level
 * codes such as METHOD_NOT_ALLOWED belong in the api layer (D-041).
 */
public enum ErrorCode {
    INVALID_WORKFLOW_DEFINITION,
    WORKFLOW_ALREADY_EXISTS,
    WORKFLOW_NOT_FOUND,
    REQUEST_ID_REQUIRED,
    ID_TOO_LONG,
    RUN_NOT_FOUND,
    WORKER_ID_REQUIRED,
    INVALID_MAX_COUNT,
    INVALID_ATTEMPT_NUMBER,
    INVALID_RESULT,
    STEP_NOT_FOUND,
    STEP_NOT_IN_PROGRESS,
    WORKER_MISMATCH,
    ATTEMPT_MISMATCH
}
