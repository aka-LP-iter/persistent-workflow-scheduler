package com.kjhaveri.scheduler.api;

/**
 * Top-level error codes that only exist because the service speaks HTTP (D-027, D-041).
 * Business codes live in {@link com.kjhaveri.scheduler.domain.ErrorCode}.
 * Every code here must have an HTTP status in {@link GlobalErrorHandler}.
 */
enum ApiErrorCode {
    MALFORMED_REQUEST,
    ENDPOINT_NOT_FOUND,
    METHOD_NOT_ALLOWED,
    UNSUPPORTED_MEDIA_TYPE,
    BODY_TOO_LARGE,
    REQUEST_REJECTED,
    INTERNAL_ERROR
}
