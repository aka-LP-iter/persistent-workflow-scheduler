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

/**
 * State-machine §5: {@link Run#complete} applies everything or nothing, even when one of its internal guards finds
 * a state the state machine rules out (review S-1 of slice 05). The public API cannot reach such a state, so each
 * test breaks one on purpose: dependent c is claimed although its dependency a has not succeeded.
 */
class RunCompleteAtomicityTest {

    /** b and c both depend on a; one attempt each. a is in progress for w1, and c is (impossibly) in progress too. */
    private final WorkflowDefinition definition =
            workflow(stepWithAttempts("a", 1, 1), stepWithAttempts("b", 1, 1, "a"), stepWithAttempts("c", 1, 1, "a"));
    private final Run run = new Run("run-1", "req-1", definition);

    @Test
    @DisplayName("state-machine §5 a final failure whose T5 walk meets an in_progress dependent changes nothing")
    void finalFailureWithBrokenDependentChangesNothing() {
        breakDependentC();
        Snapshot before = new Snapshot(run);

        IllegalStateException exception =
                catchThrowableOfType(IllegalStateException.class, () -> run.complete("a", "w1", 1, FAIL));

        assertThat(exception).isNotNull();
        assertThat(new Snapshot(run)).isEqualTo(before);
        assertThat(before.summary().steps()).extracting(RunSummary.Step::status).containsExactly(
                StepStatus.IN_PROGRESS, StepStatus.PENDING, StepStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("state-machine §5 a success whose T2 update meets an in_progress dependent changes nothing")
    void successWithBrokenDependentChangesNothing() {
        breakDependentC();
        Snapshot before = new Snapshot(run);

        IllegalStateException exception =
                catchThrowableOfType(IllegalStateException.class, () -> run.complete("a", "w1", 1, SUCCESS));

        assertThat(exception).isNotNull();
        assertThat(new Snapshot(run)).isEqualTo(before);
        assertThat(run.unmetDependencies("b")).isEqualTo(1);
    }

    private void breakDependentC() {
        assertThat(run.claim("w1", 5)).containsExactly(new ClaimedStep("a", 1));
        run.stepState("c").claim("w9");
    }

    /** Everything about the run a half-applied change could alter. */
    private record Snapshot(RunSummary summary, long version, List<String> readyStepIds, int unmetB, int unmetC) {

        Snapshot(Run run) {
            this(run.summary(), run.version(), run.readyStepIds(), run.unmetDependencies("b"),
                    run.unmetDependencies("c"));
        }
    }
}
