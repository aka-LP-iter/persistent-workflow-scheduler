package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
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

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Turns every error into the standard {@link ErrorResponse} (design §6).
 * Controllers never build error bodies themselves.
 */
@RestControllerAdvice
public class GlobalErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalErrorHandler.class);

    static final String MALFORMED_REQUEST_MESSAGE = "Request body is not valid JSON or has wrong types";

    /** The single ErrorCode → HTTP status table. Every ErrorCode must have an entry. */
    private static final Map<ErrorCode, HttpStatus> STATUS_BY_CODE;

    static {
        Map<ErrorCode, HttpStatus> table = new EnumMap<>(ErrorCode.class);
        table.put(ErrorCode.MALFORMED_REQUEST, HttpStatus.BAD_REQUEST);
        table.put(ErrorCode.ENDPOINT_NOT_FOUND, HttpStatus.NOT_FOUND);
        table.put(ErrorCode.METHOD_NOT_ALLOWED, HttpStatus.METHOD_NOT_ALLOWED);
        table.put(ErrorCode.UNSUPPORTED_MEDIA_TYPE, HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        table.put(ErrorCode.INTERNAL_ERROR, HttpStatus.INTERNAL_SERVER_ERROR);
        STATUS_BY_CODE = Collections.unmodifiableMap(table);
    }

    static HttpStatus statusFor(ErrorCode code) {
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
        return respond(ErrorCode.MALFORMED_REQUEST, MALFORMED_REQUEST_MESSAGE);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorResponse> handleUnknownPath(NoResourceFoundException exception) {
        return respond(ErrorCode.ENDPOINT_NOT_FOUND, "No endpoint for " + exception.getHttpMethod() + " /" + exception.getResourcePath());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> handleWrongMethod(HttpRequestMethodNotSupportedException exception) {
        return ResponseEntity.status(statusFor(ErrorCode.METHOD_NOT_ALLOWED))
                .headers(exception.getHeaders())
                .body(ErrorResponse.of(ErrorCode.METHOD_NOT_ALLOWED.name(),
                        "Method " + exception.getMethod() + " is not supported for this endpoint"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorResponse> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException exception) {
        return ResponseEntity.status(statusFor(ErrorCode.UNSUPPORTED_MEDIA_TYPE))
                .headers(exception.getHeaders())
                .body(ErrorResponse.of(ErrorCode.UNSUPPORTED_MEDIA_TYPE.name(), "Content type must be application/json"));
    }

    /**
     * Last resort for unexpected failures: generic message out, stack trace to the log only.
     * Other Spring MVC exceptions (which carry their own 4xx status) are rethrown so Spring
     * keeps their status instead of turning a client error into a 500.
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> handleUnexpected(Exception exception) throws Exception {
        if (exception instanceof org.springframework.web.ErrorResponse) {
            throw exception;
        }
        log.error("event=unexpected_error", exception);
        return respond(ErrorCode.INTERNAL_ERROR, "Unexpected server error");
    }

    private static ResponseEntity<ErrorResponse> respond(ErrorCode code, String message) {
        return ResponseEntity.status(statusFor(code)).body(ErrorResponse.of(code.name(), message));
    }
}
