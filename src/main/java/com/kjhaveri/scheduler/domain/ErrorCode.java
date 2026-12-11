package com.kjhaveri.scheduler.domain;

/**
 * Error codes from spec section 4. Each slice adds the codes it needs.
 * HTTP status mapping lives in the api layer (GlobalErrorHandler), not here.
 */
public enum ErrorCode {
    MALFORMED_REQUEST,

    // Framework-level errors (D-027)
    ENDPOINT_NOT_FOUND,
    METHOD_NOT_ALLOWED,
    UNSUPPORTED_MEDIA_TYPE,
    INTERNAL_ERROR
}
