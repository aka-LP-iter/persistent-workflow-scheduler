package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Turns every error into the standard {@link ErrorResponse} (design §6).
 * Controllers never build error bodies themselves.
 */
@RestControllerAdvice
public class GlobalErrorHandler {

    static final String MALFORMED_REQUEST_MESSAGE = "Request body is not valid JSON or has wrong types";

    /** The single ErrorCode → HTTP status table. Every ErrorCode must have an entry. */
    private static final Map<ErrorCode, HttpStatus> STATUS_BY_CODE;

    static {
        Map<ErrorCode, HttpStatus> table = new EnumMap<>(ErrorCode.class);
        table.put(ErrorCode.MALFORMED_REQUEST, HttpStatus.BAD_REQUEST);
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

    private static ResponseEntity<ErrorResponse> respond(ErrorCode code, String message) {
        return ResponseEntity.status(statusFor(code)).body(ErrorResponse.of(code.name(), message));
    }
}
