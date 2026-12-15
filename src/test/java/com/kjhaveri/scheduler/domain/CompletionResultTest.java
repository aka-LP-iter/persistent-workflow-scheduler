package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class CompletionResultTest {

    @Test
    @DisplayName("T-67 success and fail parse exactly")
    void parsesValidValues() {
        assertThat(CompletionResult.parse("success")).isEqualTo(CompletionResult.SUCCESS);
        assertThat(CompletionResult.parse("fail")).isEqualTo(CompletionResult.FAIL);
    }

    @ParameterizedTest(name = "T-67 result [{0}] is INVALID_RESULT")
    @NullSource
    @ValueSource(strings = {"done", "SUCCESS", "Fail", "", " success"})
    void rejectsOtherValues(String value) {
        DomainException exception = catchThrowableOfType(DomainException.class, () -> CompletionResult.parse(value));

        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(ErrorCode.INVALID_RESULT);
        assertThat(exception.getMessage()).isEqualTo("result must be success or fail");
    }
}
