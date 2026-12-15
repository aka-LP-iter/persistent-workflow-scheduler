package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.kjhaveri.scheduler.domain.CompletionResult.FAIL;
import static com.kjhaveri.scheduler.domain.CompletionResult.SUCCESS;
import static com.kjhaveri.scheduler.domain.TestWorkflows.stepWithAttempts;
import static com.kjhaveri.scheduler.domain.TestWorkflows.workflow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** T5: a final failure blocks every pending step that depends on it, directly or transitively (R-2, D-016). */
class RunBlockingTest {

    @Test
    @DisplayName("T-80 b and c both depend on a; a fails for good → b and c blocked, in definition order")
    void directDependentsBlocked() {
        WorkflowDefinition definition = workflow(once("a", 1), once("b", 1, "a"), once("c", 1, "a"));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, FAIL);

        assertThat(outcome.blockedStepIds()).containsExactly("b", "c");
        assertThat(statusOf(run, "b")).isEqualTo(StepStatus.BLOCKED);
        assertThat(statusOf(run, "c")).isEqualTo(StepStatus.BLOCKED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-81 chain a→b→c→d; a fails for good → b, c, d blocked in one call, version up by exactly 1")
    void transitiveDependentsBlockedInOneCall() {
        WorkflowDefinition definition =
                workflow(once("a", 1), once("b", 1, "a"), once("c", 1, "b"), once("d", 1, "c"));
        Run run = newRun(definition);
        run.claim("w1", 1);
        long before = run.version();

        CompletionOutcome outcome = run.complete("a", "w1", 1, FAIL);

        assertThat(outcome.blockedStepIds()).containsExactly("b", "c", "d");
        assertThat(run.version()).isEqualTo(before + 1);
        for (String stepId : List.of("b", "c", "d")) {
            assertThat(stepOf(run, stepId)).isEqualTo(new RunSummary.Step(stepId, StepStatus.BLOCKED, 0, null));
        }
        assertThat(outcome.runStatus()).isEqualTo(RunStatus.FAILED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-81 a dependent reached by two paths is blocked once, in breadth-first order")
    void dependentReachedTwiceBlockedOnce() {
        WorkflowDefinition definition =
                workflow(once("a", 1), once("b", 1, "a"), once("c", 1, "a"), once("d", 1, "b", "c"));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, FAIL);

        assertThat(outcome.blockedStepIds()).containsExactly("b", "c", "d");
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-82 diamond: b fails for good while c is in_progress → d blocked; c then succeeds late without error")
    void diamondLateSuccessAfterBlock() {
        WorkflowDefinition definition = diamond();
        Run run = diamondWithBAndCInProgress(definition);

        CompletionOutcome failed = run.complete("b", "w1", 1, FAIL);
        assertThat(failed.blockedStepIds()).containsExactly("d");
        assertThat(failed.runStatus()).isEqualTo(RunStatus.RUNNING);
        assertThat(run.unmetDependencies("d")).isEqualTo(2);
        ReadinessOracle.assertInvariants(run, definition);

        CompletionOutcome succeeded = run.complete("c", "w2", 1, SUCCESS);

        assertThat(succeeded.stepStatus()).isEqualTo(StepStatus.SUCCEEDED);
        assertThat(succeeded.blockedStepIds()).isEmpty();
        assertThat(succeeded.runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(statusOf(run, "c")).isEqualTo(StepStatus.SUCCEEDED);
        assertThat(statusOf(run, "d")).isEqualTo(StepStatus.BLOCKED);
        assertThat(run.unmetDependencies("d")).isEqualTo(1);
        assertThat(run.readyStepIds()).isEmpty();
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-82 diamond mirror (issue #13): c fails for good first, then b succeeds late without error")
    void diamondMirrorLateSuccessAfterBlock() {
        WorkflowDefinition definition = diamond();
        Run run = diamondWithBAndCInProgress(definition);

        CompletionOutcome failed = run.complete("c", "w2", 1, FAIL);
        assertThat(failed.blockedStepIds()).containsExactly("d");
        ReadinessOracle.assertInvariants(run, definition);

        CompletionOutcome succeeded = run.complete("b", "w1", 1, SUCCESS);

        assertThat(succeeded.stepStatus()).isEqualTo(StepStatus.SUCCEEDED);
        assertThat(succeeded.runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(statusOf(run, "b")).isEqualTo(StepStatus.SUCCEEDED);
        assertThat(statusOf(run, "d")).isEqualTo(StepStatus.BLOCKED);
        assertThat(run.unmetDependencies("d")).isEqualTo(1);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-83 a→b and x→y; a fails for good → b blocked, x and then y still claimable, running until y ends")
    void independentBranchContinues() {
        WorkflowDefinition definition = workflow(once("a", 2), once("b", 2, "a"), once("x", 1), once("y", 1, "x"));
        Run run = newRun(definition);
        assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("a", 1));

        CompletionOutcome failed = run.complete("a", "w1", 1, FAIL);
        assertThat(failed.blockedStepIds()).containsExactly("b");
        assertThat(failed.runStatus()).isEqualTo(RunStatus.RUNNING);
        ReadinessOracle.assertInvariants(run, definition);

        assertThat(run.claim("w1", 5)).containsExactly(new ClaimedStep("x", 1));
        assertThat(run.complete("x", "w1", 1, SUCCESS).runStatus()).isEqualTo(RunStatus.RUNNING);
        ReadinessOracle.assertInvariants(run, definition);

        assertThat(run.claim("w1", 5)).containsExactly(new ClaimedStep("y", 1));
        assertThat(run.status()).isEqualTo(RunStatus.RUNNING);
        CompletionOutcome last = run.complete("y", "w1", 1, SUCCESS);

        assertThat(last.runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(statusOf(run, "b")).isEqualTo(StepStatus.BLOCKED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-85 (U) a→b, a fails for good, nothing else left → b blocked, run failed")
    void failedAndBlockedRunIsFailed() {
        WorkflowDefinition definition = workflow(once("a", 1), once("b", 1, "a"));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, FAIL);

        assertThat(outcome.runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.summary().runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(statusOf(run, "b")).isEqualTo(StepStatus.BLOCKED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-88 blocked steps keep attemptCount 0 and no worker, and repeated claims never return them")
    void blockedStepsNeverClaimed() {
        WorkflowDefinition definition = workflow(once("a", 1), once("b", 9, "a"), once("c", 1));
        Run run = newRun(definition);
        assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("a", 1));
        run.complete("a", "w1", 1, FAIL);

        assertThat(stepOf(run, "b")).isEqualTo(new RunSummary.Step("b", StepStatus.BLOCKED, 0, null));
        assertThat(run.claim("w1", 5)).containsExactly(new ClaimedStep("c", 1));
        assertThat(run.claim("w1", 5)).isEmpty();
        assertThat(run.claim("w2", 5)).isEmpty();
        assertThat(stepOf(run, "b")).isEqualTo(new RunSummary.Step("b", StepStatus.BLOCKED, 0, null));
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-88 diamond: a second final failure leaves d blocked and unchanged, with no blocked step ids")
    void secondFinalFailureBlocksNothingNew() {
        WorkflowDefinition definition = diamond();
        Run run = diamondWithBAndCInProgress(definition);

        assertThat(run.complete("b", "w1", 1, FAIL).blockedStepIds()).containsExactly("d");
        RunSummary.Step dBefore = stepOf(run, "d");

        CompletionOutcome second = run.complete("c", "w2", 1, FAIL);

        assertThat(second.stepStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(second.blockedStepIds()).isEmpty();
        assertThat(second.runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(stepOf(run, "d")).isEqualTo(dBefore);
        assertThat(run.unmetDependencies("d")).isEqualTo(2);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-88 completing a blocked step is STEP_NOT_IN_PROGRESS and changes nothing")
    void completeBlockedStepRejected() {
        WorkflowDefinition definition = workflow(once("a", 1), once("b", 1, "a"));
        Run run = newRun(definition);
        run.claim("w1", 1);
        run.complete("a", "w1", 1, FAIL);
        RunSummary before = run.summary();
        long versionBefore = run.version();

        DomainException exception =
                catchThrowableOfType(DomainException.class, () -> run.complete("b", "w1", 1, SUCCESS));

        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(ErrorCode.STEP_NOT_IN_PROGRESS);
        assertThat(run.summary()).isEqualTo(before);
        assertThat(run.version()).isEqualTo(versionBefore);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-90 after a final failure with pending dependents, the ready set holds no blocked step")
    void readySetHoldsNoBlockedStep() {
        WorkflowDefinition definition =
                workflow(once("a", 1), once("b", 5, "a"), once("c", 5, "b"), once("x", 1));
        Run run = newRun(definition);
        assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("a", 1));

        run.complete("a", "w1", 1, FAIL);

        assertThat(run.readyStepIds()).containsExactly("x");
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-90 a run whose steps are all terminal (succeeded, failed, blocked) has nothing runnable")
    void allTerminalMixHasNothingRunnable() {
        WorkflowDefinition definition = workflow(once("s", 2), once("a", 1), once("b", 1, "a"));
        Run run = newRun(definition);
        run.claim("w1", 2);
        run.complete("s", "w1", 1, SUCCESS);
        run.complete("a", "w1", 1, FAIL);

        assertThat(run.readyStepIds()).isEmpty();
        assertThat(run.hasRunnableSteps()).isFalse();
        assertThat(run.claim("w1", 5)).isEmpty();
        assertThat(run.status()).isEqualTo(RunStatus.FAILED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-90 an all-succeeded run has nothing runnable")
    void allSucceededHasNothingRunnable() {
        WorkflowDefinition definition = workflow(once("a", 1), once("b", 1, "a"));
        Run run = newRun(definition);
        run.claim("w1", 1);
        run.complete("a", "w1", 1, SUCCESS);
        run.claim("w1", 1);
        run.complete("b", "w1", 1, SUCCESS);

        assertThat(run.readyStepIds()).isEmpty();
        assertThat(run.hasRunnableSteps()).isFalse();
        assertThat(run.claim("w1", 5)).isEmpty();
        assertThat(run.status()).isEqualTo(RunStatus.SUCCEEDED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    /** d depends on b and c, which both depend on a; every step has one attempt. */
    private static WorkflowDefinition diamond() {
        return workflow(once("a", 1), once("b", 2, "a"), once("c", 1, "a"), once("d", 1, "b", "c"));
    }

    /** a succeeded; b claimed by w1, c claimed by w2, both attempt 1. */
    private static Run diamondWithBAndCInProgress(WorkflowDefinition definition) {
        Run run = newRun(definition);
        run.claim("w1", 1);
        run.complete("a", "w1", 1, SUCCESS);
        assertThat(run.claim("w1", 1)).containsExactly(new ClaimedStep("b", 1));
        assertThat(run.claim("w2", 1)).containsExactly(new ClaimedStep("c", 1));
        ReadinessOracle.assertInvariants(run, definition);
        return run;
    }

    private static StepDefinitionDraft once(String stepId, int priority, String... dependencies) {
        return stepWithAttempts(stepId, priority, 1, dependencies);
    }

    private static StepStatus statusOf(Run run, String stepId) {
        return stepOf(run, stepId).status();
    }

    private static RunSummary.Step stepOf(Run run, String stepId) {
        return run.summary().steps().stream().filter(step -> step.stepId().equals(stepId)).findFirst().orElseThrow();
    }

    private static Run newRun(WorkflowDefinition definition) {
        return new Run("run-1", "req-1", definition);
    }
}
