package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.function.Consumer;

import static com.kjhaveri.scheduler.domain.CompletionResult.FAIL;
import static com.kjhaveri.scheduler.domain.CompletionResult.SUCCESS;
import static com.kjhaveri.scheduler.domain.TestWorkflows.step;
import static com.kjhaveri.scheduler.domain.TestWorkflows.stepWithAttempts;
import static com.kjhaveri.scheduler.domain.TestWorkflows.workflow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class RunCompleteTest {

    @Test
    @DisplayName("T-60 success moves the step to succeeded; its only-dependency dependents become ready and claimable")
    void successMakesDependentsReady() {
        WorkflowDefinition definition = workflow(step("a", 1), step("b", 2, "a"), step("c", 5, "a"));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, SUCCESS);

        assertThat(outcome).isEqualTo(new CompletionOutcome("a", StepStatus.SUCCEEDED, 1, RunStatus.RUNNING));
        assertThat(stepOf(run, "a")).isEqualTo(new RunSummary.Step("a", StepStatus.SUCCEEDED, 1, "w1"));
        assertThat(run.readyStepIds()).containsExactly("c", "b");
        ReadinessOracle.assertInvariants(run, definition);

        assertThat(run.claim("w2", 5)).containsExactly(new ClaimedStep("c", 1), new ClaimedStep("b", 1));
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-61 fail with attempts left moves the step back to pending and ready; the next claim is attempt 2 by w2")
    void failWithAttemptsLeftRetries() {
        WorkflowDefinition definition = workflow(step("a", 1), step("b", 1, "a"));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, FAIL);

        assertThat(outcome).isEqualTo(new CompletionOutcome("a", StepStatus.PENDING, 1, RunStatus.RUNNING));
        assertThat(stepOf(run, "a")).isEqualTo(new RunSummary.Step("a", StepStatus.PENDING, 1, "w1"));
        assertThat(run.readyStepIds()).containsExactly("a");
        ReadinessOracle.assertInvariants(run, definition);

        assertThat(run.claim("w2", 5)).containsExactly(new ClaimedStep("a", 2));
        assertThat(stepOf(run, "a")).isEqualTo(new RunSummary.Step("a", StepStatus.IN_PROGRESS, 2, "w2"));
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-62 maxAttempts 3, claimed and failed three times, ends failed and not ready; its dependent stays pending")
    void failOnLastAttemptFails() {
        WorkflowDefinition definition = workflow(step("a", 1), step("b", 1, "a"));
        Run run = newRun(definition);

        CompletionOutcome outcome = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("a", attempt));
            outcome = run.complete("a", "w1", attempt, FAIL);
            ReadinessOracle.assertInvariants(run, definition);
        }

        assertThat(outcome).isEqualTo(new CompletionOutcome("a", StepStatus.FAILED, 3, RunStatus.RUNNING));
        assertThat(run.readyStepIds()).isEmpty();
        // Blocking (T5) comes in slice 05: until then the dependent waits as pending.
        assertThat(stepOf(run, "b")).isEqualTo(new RunSummary.Step("b", StepStatus.PENDING, 0, null));
        assertThat(run.unmetDependencies("b")).isEqualTo(1);
        assertThat(run.claim("w1", 5)).isEmpty();
    }

    @Test
    @DisplayName("T-63 maxAttempts 1 and fail moves the step to failed at once; the single-step run is failed")
    void failWithOneAttemptFailsAtOnce() {
        WorkflowDefinition definition = workflow(stepWithAttempts("a", 1, 1));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, FAIL);

        assertThat(outcome).isEqualTo(new CompletionOutcome("a", StepStatus.FAILED, 1, RunStatus.FAILED));
        assertThat(run.readyStepIds()).isEmpty();
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-64 (U) completing a pending step is STEP_NOT_IN_PROGRESS")
    void completePendingStep() {
        assertRejectedWithoutChange(run -> run.complete("b", "w1", 1, SUCCESS), ErrorCode.STEP_NOT_IN_PROGRESS);
    }

    @Test
    @DisplayName("T-64 (U) completing a succeeded step is STEP_NOT_IN_PROGRESS")
    void completeSucceededStep() {
        assertRejectedWithoutChange(run -> run.complete("a", "w1", 1, SUCCESS),
                run -> run.complete("a", "w1", 1, SUCCESS), ErrorCode.STEP_NOT_IN_PROGRESS);
    }

    @Test
    @DisplayName("T-64 (U) the same fail completion twice is STEP_NOT_IN_PROGRESS the second time (D-019)")
    void sameCompletionTwice() {
        assertRejectedWithoutChange(run -> run.complete("a", "w1", 1, FAIL),
                run -> run.complete("a", "w1", 1, FAIL), ErrorCode.STEP_NOT_IN_PROGRESS);
    }

    @Test
    @DisplayName("T-65 (U) a different workerId is WORKER_MISMATCH")
    void wrongWorker() {
        assertRejectedWithoutChange(run -> run.complete("a", "w2", 1, SUCCESS), ErrorCode.WORKER_MISMATCH);
    }

    @Test
    @DisplayName("T-65 (U) workerId is compared exactly: different case or spaces is WORKER_MISMATCH")
    void workerComparedExactly() {
        assertRejectedWithoutChange(run -> run.complete("a", "W1", 1, SUCCESS), ErrorCode.WORKER_MISMATCH);
        assertRejectedWithoutChange(run -> run.complete("a", "w1 ", 1, SUCCESS), ErrorCode.WORKER_MISMATCH);
    }

    @Test
    @DisplayName("T-66 (U) w1 fails attempt 1, claims attempt 2, then completes attempt 1: ATTEMPT_MISMATCH")
    void staleAttempt() {
        assertRejectedWithoutChange(run -> {
            run.complete("a", "w1", 1, FAIL);
            assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("a", 2));
        }, run -> run.complete("a", "w1", 1, SUCCESS), ErrorCode.ATTEMPT_MISMATCH);
    }

    @Test
    @DisplayName("T-66 (U) an attemptNumber newer than the current attempt is ATTEMPT_MISMATCH")
    void futureAttempt() {
        assertRejectedWithoutChange(run -> {
            run.complete("a", "w1", 1, FAIL);
            assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("a", 2));
        }, run -> run.complete("a", "w1", 3, SUCCESS), ErrorCode.ATTEMPT_MISMATCH);
    }

    @Test
    @DisplayName("T-69 (U) an unknown stepId is STEP_NOT_FOUND")
    void unknownStep() {
        assertRejectedWithoutChange(run -> run.complete("zzz", "w1", 1, SUCCESS), ErrorCode.STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("T-70 (U) the step checks run in D-017 order: not in progress wins over wrong worker and attempt")
    void notInProgressBeforeWorker() {
        assertRejectedWithoutChange(run -> run.complete("b", "w2", 7, SUCCESS), ErrorCode.STEP_NOT_IN_PROGRESS);
    }

    @Test
    @DisplayName("T-70 (U) the step checks run in D-017 order: wrong worker wins over wrong attempt")
    void workerBeforeAttempt() {
        assertRejectedWithoutChange(run -> run.complete("a", "w2", 7, SUCCESS), ErrorCode.WORKER_MISMATCH);
    }

    @Test
    @DisplayName("T-70 (U) input checks come before the step checks: blank workerId on an unknown step")
    void inputBeforeStep() {
        assertRejectedWithoutChange(run -> run.complete("zzz", " ", 1, SUCCESS), ErrorCode.WORKER_ID_REQUIRED);
        assertRejectedWithoutChange(run -> run.complete("zzz", "w".repeat(129), 0, SUCCESS), ErrorCode.ID_TOO_LONG);
        assertRejectedWithoutChange(run -> run.complete("zzz", "w1", 0, SUCCESS), ErrorCode.INVALID_ATTEMPT_NUMBER);
    }

    @Test
    @DisplayName("T-68 (U) checkAttemptNumber rejects missing, 0 and negative, and accepts 1")
    void checkAttemptNumber() {
        for (Integer invalid : new Integer[] {null, 0, -1, Integer.MIN_VALUE}) {
            DomainException exception =
                    catchThrowableOfType(DomainException.class, () -> Run.checkAttemptNumber(invalid));
            assertThat(exception).as("attemptNumber %s", invalid).isNotNull();
            assertThat(exception.code()).isEqualTo(ErrorCode.INVALID_ATTEMPT_NUMBER);
        }
        Run.checkAttemptNumber(1);
    }

    @Test
    @DisplayName("T-74 d depends on b and c: not ready after b succeeds (1 unmet), ready after c succeeds (0)")
    void multipleDependencies() {
        WorkflowDefinition definition = workflow(step("b", 1), step("c", 1), step("d", 1, "b", "c"));
        Run run = newRun(definition);
        run.claim("w1", 2);

        run.complete("b", "w1", 1, SUCCESS);
        assertThat(run.unmetDependencies("d")).isEqualTo(1);
        assertThat(run.readyStepIds()).isEmpty();
        ReadinessOracle.assertInvariants(run, definition);

        run.complete("c", "w1", 1, SUCCESS);
        assertThat(run.unmetDependencies("d")).isZero();
        assertThat(run.readyStepIds()).containsExactly("d");
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-75 a priority-9 step that fails with attempts left goes before a ready priority-5 step")
    void retriedStepKeepsItsPriority() {
        WorkflowDefinition definition = workflow(step("p9", 9), step("p5", 5));
        Run run = newRun(definition);
        assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("p9", 1));

        run.complete("p9", "w1", 1, FAIL);

        assertThat(run.readyStepIds()).containsExactly("p9", "p5");
        ReadinessOracle.assertInvariants(run, definition);
        assertThat(run.claim("w2", 1)).containsExactly(new ClaimedStep("p9", 2));
        ReadinessOracle.assertInvariants(run, definition);
    }

    @ParameterizedTest(name = "D-060 a completion that ends in {0} adds 1 to the version")
    @EnumSource(value = StepStatus.class, names = {"SUCCEEDED", "PENDING", "FAILED"})
    void completionBumpsVersionOnce(StepStatus expected) {
        int maxAttempts = expected == StepStatus.FAILED ? 1 : 3;
        CompletionResult result = expected == StepStatus.SUCCEEDED ? SUCCESS : FAIL;
        Run run = newRun(workflow(stepWithAttempts("a", 1, maxAttempts)));
        run.claim("w1", 1);
        long before = run.version();

        CompletionOutcome outcome = run.complete("a", "w1", 1, result);

        assertThat(outcome.stepStatus()).isEqualTo(expected);
        assertThat(run.version()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("a dependent of a step with a repeated dependency becomes ready after one success")
    void repeatedDependencyCountsOnce() {
        WorkflowDefinition definition = workflow(step("a", 1), step("b", 1, "a", "a"));
        Run run = newRun(definition);
        run.claim("w1", 1);

        run.complete("a", "w1", 1, SUCCESS);

        assertThat(run.readyStepIds()).containsExactly("b");
        ReadinessOracle.assertInvariants(run, definition);
    }

    /** Run a, b (depends on a), c; "a" claimed by w1 as attempt 1. */
    private static void assertRejectedWithoutChange(Consumer<Run> rejected, ErrorCode expectedCode) {
        assertRejectedWithoutChange(run -> { }, rejected, expectedCode);
    }

    private static void assertRejectedWithoutChange(Consumer<Run> setUp, Consumer<Run> rejected, ErrorCode expectedCode) {
        WorkflowDefinition definition = workflow(step("a", 2), step("b", 1, "a"), step("c", 1));
        Run run = newRun(definition);
        assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("a", 1));
        setUp.accept(run);
        RunSummary summaryBefore = run.summary();
        List<String> readyBefore = run.readyStepIds();
        int unmetBefore = run.unmetDependencies("b");
        long versionBefore = run.version();

        DomainException exception = catchThrowableOfType(DomainException.class, () -> rejected.accept(run));

        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(expectedCode);
        assertThat(run.summary()).isEqualTo(summaryBefore);
        assertThat(run.readyStepIds()).isEqualTo(readyBefore);
        assertThat(run.unmetDependencies("b")).isEqualTo(unmetBefore);
        assertThat(run.version()).isEqualTo(versionBefore);
        ReadinessOracle.assertInvariants(run, definition);
    }

    private static RunSummary.Step stepOf(Run run, String stepId) {
        return run.summary().steps().stream().filter(step -> step.stepId().equals(stepId)).findFirst().orElseThrow();
    }

    private static Run newRun(WorkflowDefinition definition) {
        return new Run("run-1", "req-1", definition);
    }
}
