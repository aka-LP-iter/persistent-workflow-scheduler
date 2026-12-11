package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.ErrorDetail;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalErrorHandlerTest {

    private final GlobalErrorHandler handler = new GlobalErrorHandler();

    @ParameterizedTest
    @EnumSource(ErrorCode.class)
    @DisplayName("T-03 every ErrorCode has an HTTP status in the single status table")
    void everyErrorCodeHasStatus(ErrorCode code) {
        assertThat(GlobalErrorHandler.statusFor(code)).isNotNull();
    }

    @Test
    @DisplayName("T-03 DomainException maps to its status and keeps details in order")
    void domainExceptionBodyKeepsDetails() {
        var details = List.of(
                new ErrorDetail(ErrorCode.MALFORMED_REQUEST, "first", "a"),
                new ErrorDetail(ErrorCode.MALFORMED_REQUEST, "second", null));
        var exception = new DomainException(ErrorCode.MALFORMED_REQUEST, "bad input", details);

        ResponseEntity<ErrorResponse> response = handler.handleDomainException(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(new ErrorResponse(
                "MALFORMED_REQUEST",
                "bad input",
                List.of(new ErrorResponse.Detail("MALFORMED_REQUEST", "first", "a"),
                        new ErrorResponse.Detail("MALFORMED_REQUEST", "second", null))));
    }

    @Test
    @DisplayName("T-03 DomainException details are an unmodifiable copy")
    void domainExceptionDetailsAreUnmodifiable() {
        var exception = new DomainException(ErrorCode.MALFORMED_REQUEST, "bad input");

        assertThat(exception.details()).isEmpty();
        assertThat(exception.details()).isUnmodifiable();
    }
}
