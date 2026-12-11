package com.kjhaveri.scheduler.domain;

/**
 * Top-level error codes (spec §4.2, §2.1 and D-027). Each slice adds the codes it needs.
 * Every code here must have an HTTP status in the api layer's table (GlobalErrorHandler).
 * Codes that only appear inside {@code details} belong in {@link DetailCode}.
 */
public enum ErrorCode {
    MALFORMED_REQUEST,

    // Framework-level errors (D-027)
    ENDPOINT_NOT_FOUND,
    METHOD_NOT_ALLOWED,
    UNSUPPORTED_MEDIA_TYPE,
    INTERNAL_ERROR
}
