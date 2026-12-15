package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.kjhaveri.scheduler.domain.CompletionResult.FAIL;
import static com.kjhaveri.scheduler.domain.CompletionResult.SUCCESS;
import static com.kjhaveri.scheduler.domain.TestWorkflows.step;
import static com.kjhaveri.scheduler.domain.TestWorkflows.stepWithAttempts;
import static com.kjhaveri.scheduler.domain.TestWorkflows.workflow;
import static org.assertj.core.api.Assertions.assertThat;

/** Run status derived from step statuses on every read (R-7, state-machine §3, D-004, I-8). */
class RunStatusTest {

    @Test
    @DisplayName("a fresh run is running")
    void freshRunIsRunning() {
        WorkflowDefinition definition = workflow(step("a", 1), step("b", 1, "a"));
        Run run = newRun(definition);

        assertThat(run.status()).isEqualTo(RunStatus.RUNNING);
        assertThat(run.summary().runStatus()).isEqualTo(RunStatus.RUNNING);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-84 (U) a→b, both succeed: the run is succeeded, in status, summary and the last outcome")
    void allSucceededChain() {
        WorkflowDefinition definition = workflow(step("a", 1), step("b", 1, "a"));
        Run run = newRun(definition);

        run.claim("w1", 1);
        CompletionOutcome first = run.complete("a", "w1", 1, SUCCESS);
        assertThat(first.runStatus()).isEqualTo(RunStatus.RUNNING);
        ReadinessOracle.assertInvariants(run, definition);

        run.claim("w1", 1);
        CompletionOutcome last = run.complete("b", "w1", 1, SUCCESS);

        assertThat(last.runStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run.summary().runStatus()).isEqualTo(RunStatus.SUCCEEDED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-84 (U) a single step that succeeds makes the run succeeded")
    void singleStepSucceeds() {
        WorkflowDefinition definition = workflow(step("a", 1));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, SUCCESS);

        assertThat(outcome.runStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run.summary().runStatus()).isEqualTo(RunStatus.SUCCEEDED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-85 (U) a single step that fails for good makes the run failed")
    void singleStepFails() {
        WorkflowDefinition definition = workflow(stepWithAttempts("a", 1, 1));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, FAIL);

        assertThat(outcome.runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.summary().runStatus()).isEqualTo(RunStatus.FAILED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-86 a fails for good while independent b is in_progress: running; then b succeeds: failed")
    void independentBranchKeepsRunRunning() {
        WorkflowDefinition definition = workflow(stepWithAttempts("a", 2, 1), stepWithAttempts("b", 1, 1));
        Run run = newRun(definition);
        assertThat(run.claim("w1", 2)).containsExactly(new ClaimedStep("a", 1), new ClaimedStep("b", 1));
        ReadinessOracle.assertInvariants(run, definition);

        CompletionOutcome failed = run.complete("a", "w1", 1, FAIL);
        assertThat(failed.runStatus()).isEqualTo(RunStatus.RUNNING);
        assertThat(run.status()).isEqualTo(RunStatus.RUNNING);
        ReadinessOracle.assertInvariants(run, definition);

        CompletionOutcome succeeded = run.complete("b", "w1", 1, SUCCESS);
        assertThat(succeeded.runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.summary().runStatus()).isEqualTo(RunStatus.FAILED);
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("a retry keeps the run running")
    void retryKeepsRunning() {
        WorkflowDefinition definition = workflow(stepWithAttempts("a", 1, 2));
        Run run = newRun(definition);
        run.claim("w1", 1);

        CompletionOutcome outcome = run.complete("a", "w1", 1, FAIL);

        assertThat(outcome.runStatus()).isEqualTo(RunStatus.RUNNING);
        ReadinessOracle.assertInvariants(run, definition);
    }

    private static Run newRun(WorkflowDefinition definition) {
        return new Run("run-1", "req-1", definition);
    }
}
