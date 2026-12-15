package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class IdRulesTest {

    @ParameterizedTest(name = "T-33 requestId [{0}] is REQUEST_ID_REQUIRED")
    @NullSource
    @ValueSource(strings = {"", "  ", "\t"})
    void missingRequestId(String requestId) {
        assertRejected(requestId, ErrorCode.REQUEST_ID_REQUIRED);
    }

    @Test
    @DisplayName("T-33 a requestId of 129 characters is ID_TOO_LONG, and its value is not repeated")
    void tooLongRequestId() {
        String requestId = "x".repeat(129);

        DomainException exception = assertRejected(requestId, ErrorCode.ID_TOO_LONG);

        assertThat(exception).hasMessageNotContaining(requestId);
    }

    @Test
    @DisplayName("T-33 a requestId of 129 spaces is REQUEST_ID_REQUIRED, because blank is checked first")
    void blankWinsOverTooLong() {
        assertRejected(" ".repeat(129), ErrorCode.REQUEST_ID_REQUIRED);
    }

    @Test
    @DisplayName("T-33 a requestId of 128 characters is accepted")
    void longestRequestId() {
        assertThatCode(() -> IdRules.checkRequestId("x".repeat(128))).doesNotThrowAnyException();
    }

    private static DomainException assertRejected(String requestId, ErrorCode expectedCode) {
        DomainException exception =
                catchThrowableOfType(DomainException.class, () -> IdRules.checkRequestId(requestId));
        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(expectedCode);
        return exception;
    }

    @ParameterizedTest(name = "T-47 workerId [{0}] is WORKER_ID_REQUIRED")
    @NullSource
    @ValueSource(strings = {"", "  ", "\t"})
    void missingWorkerId(String workerId) {
        assertWorkerIdRejected(workerId, ErrorCode.WORKER_ID_REQUIRED);
    }

    @Test
    @DisplayName("T-47 a workerId of 129 characters is ID_TOO_LONG, and its value is not repeated")
    void tooLongWorkerId() {
        String workerId = "w".repeat(129);

        DomainException exception = assertWorkerIdRejected(workerId, ErrorCode.ID_TOO_LONG);

        assertThat(exception).hasMessageNotContaining(workerId);
    }

    @Test
    @DisplayName("T-47 a workerId of 128 characters is accepted")
    void longestWorkerId() {
        assertThatCode(() -> IdRules.checkWorkerId("w".repeat(128))).doesNotThrowAnyException();
    }

    private static DomainException assertWorkerIdRejected(String workerId, ErrorCode expectedCode) {
        DomainException exception =
                catchThrowableOfType(DomainException.class, () -> IdRules.checkWorkerId(workerId));
        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(expectedCode);
        return exception;
    }
}
