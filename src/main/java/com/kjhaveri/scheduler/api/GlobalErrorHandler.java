package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.application.LogValues;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

import static java.util.Map.entry;

/**
 * Turns every error into the standard {@link ErrorResponse} (design §6).
 * Controllers never build error bodies themselves.
 */
@RestControllerAdvice
public class GlobalErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalErrorHandler.class);

    static final String ENDPOINT_NOT_FOUND_MESSAGE = "No endpoint for this method and path";

    /** Fixed, like the 404: the method is the client's, and a response never echoes client input (D-068). */
    static final String METHOD_NOT_ALLOWED_MESSAGE = "The method is not supported for this endpoint";

    static final String UNSUPPORTED_MEDIA_TYPE_MESSAGE = "Content type must be application/json";

    static final String INTERNAL_ERROR_MESSAGE = "Unexpected server error";

    static final String MALFORMED_REQUEST_MESSAGE =
            "Request body is not valid JSON, or has wrong types, repeated fields, or unknown fields where they are not allowed";

    /** The single error code → HTTP status table. Every ErrorCode and ApiErrorCode must have an entry. */
    private static final Map<Enum<?>, HttpStatus> STATUS_BY_CODE = Map.ofEntries(
            entry(ErrorCode.INVALID_WORKFLOW_DEFINITION, HttpStatus.BAD_REQUEST),
            entry(ErrorCode.WORKFLOW_ALREADY_EXISTS, HttpStatus.CONFLICT),
            entry(ErrorCode.WORKFLOW_NOT_FOUND, HttpStatus.NOT_FOUND),
            entry(ErrorCode.REQUEST_ID_REQUIRED, HttpStatus.BAD_REQUEST),
            entry(ErrorCode.ID_TOO_LONG, HttpStatus.BAD_REQUEST),
            entry(ErrorCode.RUN_NOT_FOUND, HttpStatus.NOT_FOUND),
            entry(ErrorCode.WORKER_ID_REQUIRED, HttpStatus.BAD_REQUEST),
            entry(ErrorCode.INVALID_MAX_COUNT, HttpStatus.BAD_REQUEST),
            entry(ErrorCode.INVALID_ATTEMPT_NUMBER, HttpStatus.BAD_REQUEST),
            entry(ErrorCode.INVALID_RESULT, HttpStatus.BAD_REQUEST),
            entry(ErrorCode.STEP_NOT_FOUND, HttpStatus.NOT_FOUND),
            entry(ErrorCode.STEP_NOT_IN_PROGRESS, HttpStatus.CONFLICT),
            entry(ErrorCode.WORKER_MISMATCH, HttpStatus.CONFLICT),
            entry(ErrorCode.ATTEMPT_MISMATCH, HttpStatus.CONFLICT),

            entry(ApiErrorCode.MALFORMED_REQUEST, HttpStatus.BAD_REQUEST),
            entry(ApiErrorCode.ENDPOINT_NOT_FOUND, HttpStatus.NOT_FOUND),
            entry(ApiErrorCode.METHOD_NOT_ALLOWED, HttpStatus.METHOD_NOT_ALLOWED),
            entry(ApiErrorCode.UNSUPPORTED_MEDIA_TYPE, HttpStatus.UNSUPPORTED_MEDIA_TYPE),
            // 400, not 413: NFR-7 and D-039 fix 400 for an oversized body (D-067).
            entry(ApiErrorCode.BODY_TOO_LARGE, HttpStatus.BAD_REQUEST),
            // Any other 4xx raised before the request reached Spring MVC (D-069, D-070).
            entry(ApiErrorCode.REQUEST_REJECTED, HttpStatus.BAD_REQUEST),
            entry(ApiErrorCode.INTERNAL_ERROR, HttpStatus.INTERNAL_SERVER_ERROR));

    static HttpStatus statusFor(ErrorCode code) {
        return lookUpStatus(code);
    }

    static HttpStatus statusFor(ApiErrorCode code) {
        return lookUpStatus(code);
    }

    private static HttpStatus lookUpStatus(Enum<?> code) {
        HttpStatus status = STATUS_BY_CODE.get(code);
        if (status == null) {
            throw new IllegalStateException("No HTTP status mapped for " + code);
        }
        return status;
    }

    @ExceptionHandler(DomainException.class)
    ResponseEntity<ErrorResponse> handleDomainException(DomainException exception) {
        return ResponseEntity.status(statusFor(exception.code())).body(ErrorResponse.from(exception));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException exception) {
        return respond(ApiErrorCode.MALFORMED_REQUEST, MALFORMED_REQUEST_MESSAGE);
    }

    @ExceptionHandler(RequestBodyTooLargeException.class)
    ResponseEntity<ErrorResponse> handleBodyTooLarge(RequestBodyTooLargeException exception) {
        return respond(ApiErrorCode.BODY_TOO_LARGE, exception.getMessage());
    }

    /** A fixed message: the path is the client's, and a response never echoes client input (D-046, D-068). */
    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorResponse> handleUnknownPath(NoResourceFoundException exception) {
        return respond(ApiErrorCode.ENDPOINT_NOT_FOUND, ENDPOINT_NOT_FOUND_MESSAGE);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> handleWrongMethod(HttpRequestMethodNotSupportedException exception) {
        return ResponseEntity.status(statusFor(ApiErrorCode.METHOD_NOT_ALLOWED))
                .headers(exception.getHeaders())
                .body(ErrorResponse.of(ApiErrorCode.METHOD_NOT_ALLOWED.name(), METHOD_NOT_ALLOWED_MESSAGE));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorResponse> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException exception) {
        return ResponseEntity.status(statusFor(ApiErrorCode.UNSUPPORTED_MEDIA_TYPE))
                .headers(exception.getHeaders())
                .body(ErrorResponse.of(ApiErrorCode.UNSUPPORTED_MEDIA_TYPE.name(), UNSUPPORTED_MEDIA_TYPE_MESSAGE));
    }

    /**
     * Last resort for unexpected failures: generic message out; method, escaped path and stack trace to the log only
     * (D-068).
     * Other Spring MVC exceptions (which carry their own 4xx status) are rethrown so Spring
     * keeps their status instead of turning a client error into a 500.
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> handleUnexpected(Exception exception, HttpServletRequest request) throws Exception {
        if (exception instanceof org.springframework.web.ErrorResponse) {
            throw exception;
        }
        log.error("event=unexpected_error method={} path={}",
                request.getMethod(), LogValues.escape(request.getRequestURI()), exception);
        return respond(ApiErrorCode.INTERNAL_ERROR, INTERNAL_ERROR_MESSAGE);
    }

    private static ResponseEntity<ErrorResponse> respond(ApiErrorCode code, String message) {
        return ResponseEntity.status(statusFor(code)).body(ErrorResponse.of(code.name(), message));
    }
}
