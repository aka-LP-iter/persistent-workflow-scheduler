package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StepStateTest {

    @Test
    @DisplayName("T1 moves a pending step to in_progress, counts the attempt and keeps the worker")
    void claimPendingStep() {
        StepState state = new StepState(0);

        int attemptNumber = state.claim("w1");

        assertThat(attemptNumber).isEqualTo(1);
        assertThat(state.status()).isEqualTo(StepStatus.IN_PROGRESS);
        assertThat(state.attemptCount()).isEqualTo(1);
        assertThat(state.lastWorkerId()).isEqualTo("w1");
    }

    @Test
    @DisplayName("claiming a step that is not pending is a programming error and changes nothing")
    void claimInProgressStepThrows() {
        StepState state = new StepState(0);
        state.claim("w1");

        assertThatThrownBy(() -> state.claim("w2")).isInstanceOf(IllegalStateException.class);
        assertThat(state.attemptCount()).isEqualTo(1);
        assertThat(state.lastWorkerId()).isEqualTo("w1");
    }

    @Test
    @DisplayName("a new step state keeps its unmetDependencies")
    void unmetDependencies() {
        assertThat(new StepState(2).unmetDependencies()).isEqualTo(2);
    }
}
