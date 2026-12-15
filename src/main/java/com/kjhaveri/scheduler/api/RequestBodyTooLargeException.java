package com.kjhaveri.scheduler.api;

/**
 * A request body is over {@link RequestBodyLimit#MAX_BODY_BYTES} (D-067). Unchecked on purpose: Spring wraps an
 * {@code IOException} from the body read into {@code HttpMessageNotReadableException}, which would hide it as
 * {@code MALFORMED_REQUEST}.
 */
class RequestBodyTooLargeException extends RuntimeException {

    RequestBodyTooLargeException() {
        super("Request body is larger than 1 MB");
    }
}
