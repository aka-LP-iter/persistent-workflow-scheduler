package com.kjhaveri.scheduler.domain;

import java.util.List;
import java.util.Objects;

/**
 * The single exception type thrown by domain and application code (design §6).
 * The api layer maps its {@link ErrorCode} to an HTTP status.
 */
public class DomainException extends RuntimeException {

    private final ErrorCode code;
    private final List<ErrorDetail> details;

    public DomainException(ErrorCode code, String message) {
        this(code, message, List.of());
    }

    public DomainException(ErrorCode code, String message, List<ErrorDetail> details) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
        this.details = List.copyOf(details);
    }

    public ErrorCode code() {
        return code;
    }

    /** Unmodifiable; empty unless several problems are reported together. */
    public List<ErrorDetail> details() {
        return details;
    }
}
