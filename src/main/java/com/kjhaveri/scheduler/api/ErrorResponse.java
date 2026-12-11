package com.kjhaveri.scheduler.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorDetail;

import java.util.List;

/**
 * The one error body for every error (spec §2, NFR-11).
 * {@code details} is omitted when empty; it is only filled for definition validation.
 */
public record ErrorResponse(
        String code,
        String message,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Detail> details) {

    public ErrorResponse {
        details = details == null ? List.of() : List.copyOf(details);
    }

    static ErrorResponse of(String code, String message) {
        return new ErrorResponse(code, message, List.of());
    }

    static ErrorResponse from(DomainException exception) {
        return new ErrorResponse(
                exception.code().name(),
                exception.getMessage(),
                exception.details().stream().map(Detail::from).toList());
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Detail(String code, String message, String field) {

        static Detail from(ErrorDetail detail) {
            return new Detail(detail.code().name(), detail.message(), detail.field());
        }
    }
}
