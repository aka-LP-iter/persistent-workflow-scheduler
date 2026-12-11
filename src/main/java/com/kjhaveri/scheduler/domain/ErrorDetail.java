package com.kjhaveri.scheduler.domain;

import java.util.Objects;

/**
 * One problem inside a {@link DomainException}, e.g. one definition validation error.
 *
 * @param field the offending field, or {@code null} when the problem is not tied to one field
 */
public record ErrorDetail(DetailCode code, String message, String field) {

    public ErrorDetail {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
    }
}
