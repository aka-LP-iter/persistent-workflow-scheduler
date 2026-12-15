package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StepStateTest {

    @Test
    @DisplayName("T1 moves a pending step to in_progress, counts the attempt and keeps the worker")
    void claimPendingStep() {
        StepState state = stateOf(3);

        int attemptNumber = state.claim("w1");

        assertThat(attemptNumber).isEqualTo(1);
        assertThat(state.status()).isEqualTo(StepStatus.IN_PROGRESS);
        assertThat(state.attemptCount()).isEqualTo(1);
        assertThat(state.lastWorkerId()).isEqualTo("w1");
    }

    @Test
    @DisplayName("claiming a step that is not pending is a programming error and changes nothing")
    void claimInProgressStepThrows() {
        StepState state = stateOf(3);
        state.claim("w1");

        assertThatThrownBy(() -> state.claim("w2")).isInstanceOf(IllegalStateException.class)
                .hasMessage("A step must be pending to be claimed, this one is in_progress");
        assertThat(state.attemptCount()).isEqualTo(1);
        assertThat(state.lastWorkerId()).isEqualTo("w1");
    }

    @Test
    @DisplayName("a new step state starts with one unmet dependency per distinct dependency, and keeps its definition")
    void unmetDependencies() {
        StepDefinition definition = new StepDefinition("c", 1, 3, Set.of("a", "b"));
        StepState state = new StepState(definition);

        assertThat(state.unmetDependencies()).isEqualTo(2);
        assertThat(state.definition()).isSameAs(definition);
    }

    @Test
    @DisplayName("T2 moves an in_progress step to succeeded, keeping attemptCount and worker")
    void succeed() {
        StepState state = stateOf(3);
        state.claim("w1");

        state.succeed();

        assertThat(state.status()).isEqualTo(StepStatus.SUCCEEDED);
        assertThat(state.attemptCount()).isEqualTo(1);
        assertThat(state.lastWorkerId()).isEqualTo("w1");
    }

    @Test
    @DisplayName("T3 moves an in_progress step with attempts left back to pending, keeping attemptCount and worker")
    void retry() {
        StepState state = stateOf(2);
        state.claim("w1");
        assertThat(state.hasAttemptsLeft()).isTrue();

        state.retry();

        assertThat(state.status()).isEqualTo(StepStatus.PENDING);
        assertThat(state.attemptCount()).isEqualTo(1);
        assertThat(state.lastWorkerId()).isEqualTo("w1");
    }

    @Test
    @DisplayName("T4 moves an in_progress step on its last attempt to failed")
    void fail() {
        StepState state = stateOf(1);
        state.claim("w1");
        assertThat(state.hasAttemptsLeft()).isFalse();

        state.fail();

        assertThat(state.status()).isEqualTo(StepStatus.FAILED);
        assertThat(state.attemptCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("succeed, retry and fail on a pending step throw and change nothing")
    void completionOnPendingStepThrows() {
        StepState state = stateOf(3);

        assertThatThrownBy(state::succeed).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(state::retry).isInstanceOf(IllegalStateException.class)
                .hasMessage("A step must be in_progress to be retried, this one is pending");
        assertThatThrownBy(state::fail).isInstanceOf(IllegalStateException.class);
        assertThat(state.status()).isEqualTo(StepStatus.PENDING);
        assertThat(state.attemptCount()).isZero();
    }

    @Test
    @DisplayName("succeed on a succeeded step throws")
    void succeedTwiceThrows() {
        StepState state = stateOf(3);
        state.claim("w1");
        state.succeed();

        assertThatThrownBy(state::succeed).isInstanceOf(IllegalStateException.class);
        assertThat(state.status()).isEqualTo(StepStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("retry with no attempts left throws and changes nothing (I-3)")
    void retryWithoutAttemptsLeftThrows() {
        StepState state = stateOf(1);
        state.claim("w1");

        assertThatThrownBy(state::retry).isInstanceOf(IllegalStateException.class);
        assertThat(state.status()).isEqualTo(StepStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("fail with attempts left throws and changes nothing")
    void failWithAttemptsLeftThrows() {
        StepState state = stateOf(2);
        state.claim("w1");

        assertThatThrownBy(state::fail).isInstanceOf(IllegalStateException.class);
        assertThat(state.status()).isEqualTo(StepStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("dependencySucceeded lowers unmetDependencies and returns the new count")
    void dependencySucceeded() {
        StepState state = new StepState(new StepDefinition("c", 1, 3, Set.of("a", "b")));

        assertThat(state.dependencySucceeded()).isEqualTo(1);
        assertThat(state.dependencySucceeded()).isZero();
        assertThat(state.unmetDependencies()).isZero();
    }

    @Test
    @DisplayName("dependencySucceeded at 0 throws and changes nothing")
    void dependencySucceededAtZeroThrows() {
        StepState state = stateOf(3);

        assertThatThrownBy(state::dependencySucceeded).isInstanceOf(IllegalStateException.class);
        assertThat(state.unmetDependencies()).isZero();
    }

    @Test
    @DisplayName("dependencySucceeded on an in_progress step throws and changes nothing")
    void dependencySucceededNotPendingThrows() {
        // StepState does not check readiness itself (Run does), so it can be claimed with unmet dependencies here.
        StepState state = new StepState(new StepDefinition("c", 1, 3, Set.of("a", "b")));
        state.claim("w1");

        assertThatThrownBy(state::dependencySucceeded).isInstanceOf(IllegalStateException.class);
        assertThat(state.unmetDependencies()).isEqualTo(2);
    }

    @Test
    @DisplayName("T-88 T5 moves a pending step to blocked, keeping attemptCount 0 and no worker (I-6)")
    void block() {
        StepState state = new StepState(new StepDefinition("b", 1, 3, Set.of("a")));

        state.block();

        assertThat(state.status()).isEqualTo(StepStatus.BLOCKED);
        assertThat(state.attemptCount()).isZero();
        assertThat(state.lastWorkerId()).isNull();
        assertThat(state.unmetDependencies()).isEqualTo(1);
    }

    @Test
    @DisplayName("T-88 block on an in_progress, succeeded, failed or blocked step throws and changes nothing")
    void blockNotPendingThrows() {
        StepState inProgress = stateOf(1);
        inProgress.claim("w1");
        assertThatThrownBy(inProgress::block).isInstanceOf(IllegalStateException.class)
                .hasMessage("A step must be pending to be blocked, this one is in_progress");
        assertThat(inProgress.status()).isEqualTo(StepStatus.IN_PROGRESS);

        StepState succeeded = stateOf(1);
        succeeded.claim("w1");
        succeeded.succeed();
        assertThatThrownBy(succeeded::block).isInstanceOf(IllegalStateException.class);
        assertThat(succeeded.status()).isEqualTo(StepStatus.SUCCEEDED);

        StepState failed = stateOf(1);
        failed.claim("w1");
        failed.fail();
        assertThatThrownBy(failed::block).isInstanceOf(IllegalStateException.class);
        assertThat(failed.status()).isEqualTo(StepStatus.FAILED);

        StepState blocked = stateOf(1);
        blocked.block();
        assertThatThrownBy(blocked::block).isInstanceOf(IllegalStateException.class);
        assertThat(blocked.status()).isEqualTo(StepStatus.BLOCKED);
    }

    @Test
    @DisplayName("T-82 dependencySucceeded on a blocked step lowers the count and leaves it blocked (I-11)")
    void dependencySucceededOnBlockedStep() {
        StepState state = new StepState(new StepDefinition("d", 1, 3, Set.of("b", "c")));
        state.block();

        assertThat(state.dependencySucceeded()).isEqualTo(1);
        assertThat(state.status()).isEqualTo(StepStatus.BLOCKED);
    }

    @Test
    @DisplayName("dependencySucceeded on a blocked step at 0 throws and changes nothing")
    void dependencySucceededOnBlockedAtZeroThrows() {
        StepState state = stateOf(3);
        state.block();

        assertThatThrownBy(state::dependencySucceeded).isInstanceOf(IllegalStateException.class);
        assertThat(state.unmetDependencies()).isZero();
    }

    private static StepState stateOf(int maxAttempts) {
        return new StepState(new StepDefinition("a", 1, maxAttempts, Set.of()));
    }
}
