package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.DetailCode;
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
    @DisplayName("every ErrorCode has an HTTP status in the single status table")
    void everyErrorCodeHasStatus(ErrorCode code) {
        assertThat(GlobalErrorHandler.statusFor(code)).isNotNull();
    }

    @ParameterizedTest
    @EnumSource(ApiErrorCode.class)
    @DisplayName("every ApiErrorCode has an HTTP status in the single status table")
    void everyApiErrorCodeHasStatus(ApiErrorCode code) {
        assertThat(GlobalErrorHandler.statusFor(code)).isNotNull();
    }

    @Test
    @DisplayName("DomainException maps to its status and keeps details in order")
    void domainExceptionBodyKeepsDetails() {
        var details = List.of(
                new ErrorDetail(DetailCode.EMPTY_STEPS, "first", "steps"),
                new ErrorDetail(DetailCode.DEPENDENCY_CYCLE, "second", null));
        var exception = new DomainException(ErrorCode.INVALID_WORKFLOW_DEFINITION, "bad input", details);

        ResponseEntity<ErrorResponse> response = handler.handleDomainException(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(new ErrorResponse(
                "INVALID_WORKFLOW_DEFINITION",
                "bad input",
                List.of(new ErrorResponse.Detail("EMPTY_STEPS", "first", "steps"),
                        new ErrorResponse.Detail("DEPENDENCY_CYCLE", "second", null))));
    }

    @Test
    @DisplayName("DomainException details are an unmodifiable copy")
    void domainExceptionDetailsAreUnmodifiable() {
        var exception = new DomainException(ErrorCode.INVALID_WORKFLOW_DEFINITION, "bad input");

        assertThat(exception.details()).isEmpty();
        assertThat(exception.details()).isUnmodifiable();
    }
}
