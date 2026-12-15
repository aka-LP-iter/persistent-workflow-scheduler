package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static com.kjhaveri.scheduler.domain.CompletionResult.FAIL;
import static com.kjhaveri.scheduler.domain.CompletionResult.SUCCESS;
import static com.kjhaveri.scheduler.domain.StepStatus.BLOCKED;
import static com.kjhaveri.scheduler.domain.StepStatus.FAILED;
import static com.kjhaveri.scheduler.domain.StepStatus.IN_PROGRESS;
import static com.kjhaveri.scheduler.domain.StepStatus.PENDING;
import static com.kjhaveri.scheduler.domain.StepStatus.SUCCEEDED;
import static com.kjhaveri.scheduler.domain.TestWorkflows.stepWithAttempts;
import static com.kjhaveri.scheduler.domain.TestWorkflows.workflow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A run's stored state, and rebuilding a run from it, as a database adapter would (D-072). */
class RunRestoreTest {

    /** a → b → d, a → c; b has 2 attempts, the rest 1. */
    private static final WorkflowDefinition DEFINITION = workflow(
            stepWithAttempts("a", 3, 1),
            stepWithAttempts("b", 2, 2, "a"),
            stepWithAttempts("c", 1, 1, "a"),
            stepWithAttempts("d", 1, 1, "b"));

    @Test
    @DisplayName("T-113 a new run's snapshot has every step pending, sorted by stepId, and restores to an equal run")
    void newRunRoundTrip() {
        Run run = new Run("run-1", "req-1", DEFINITION);

        RunSnapshot snapshot = run.snapshot();

        assertThat(snapshot.runId()).isEqualTo("run-1");
        assertThat(snapshot.requestId()).isEqualTo("req-1");
        assertThat(snapshot.definition()).isSameAs(DEFINITION);
        assertThat(snapshot.version()).isZero();
        assertThat(snapshot.steps()).extracting(RunSnapshot.Step::stepId).containsExactly("a", "b", "c", "d");
        assertThat(snapshot.steps()).allSatisfy(step -> {
            assertThat(step.status()).isEqualTo(PENDING);
            assertThat(step.attemptCount()).isZero();
            assertThat(step.lastWorkerId()).isNull();
        });
        assertRestoresEqual(run);
    }

    @Test
    @DisplayName("T-113 a run mid-way (succeeded, retried, in progress) restores with the same ready set, counts and version")
    void midRunRoundTrip() {
        Run run = new Run("run-1", "req-1", DEFINITION);
        run.claim("w1", 1);
        run.complete("a", "w1", 1, SUCCESS);
        run.claim("w2", 1);
        run.complete("b", "w2", 1, FAIL);  // b back to pending, attempt 1 used
        run.claim("w3", 1);                // b again, attempt 2, in progress

        assertRestoresEqual(run);
        assertThat(Run.restore(run.snapshot()).readyStepIds()).containsExactly("c");
    }

    @Test
    @DisplayName("T-113 a failed run with blocked steps restores equal, and stays failed")
    void failedRunRoundTrip() {
        Run run = new Run("run-1", "req-1", DEFINITION);
        run.claim("w1", 1);
        run.complete("a", "w1", 1, FAIL);

        Run restored = assertRestoresEqual(run);

        assertThat(restored.status()).isEqualTo(RunStatus.FAILED);
        assertThat(restored.hasRunnableSteps()).isFalse();
    }

    @Test
    @DisplayName("T-113 a restored run goes on exactly like the original: same claims, outcomes and version")
    void restoredRunContinuesLikeOriginal() {
        Run original = new Run("run-1", "req-1", DEFINITION);
        original.claim("w1", 1);
        original.complete("a", "w1", 1, SUCCESS);
        Run restored = Run.restore(original.snapshot());

        for (Run run : List.of(original, restored)) {
            assertThat(run.claim("w2", 5)).containsExactly(new ClaimedStep("b", 1), new ClaimedStep("c", 1));
            assertThat(run.complete("b", "w2", 1, FAIL).stepStatus()).isEqualTo(PENDING);
            assertThat(run.claim("w2", 5)).containsExactly(new ClaimedStep("b", 2));
            assertThat(run.complete("b", "w2", 2, FAIL).blockedStepIds()).containsExactly("d");
        }
        assertThat(restored.snapshot()).isEqualTo(original.snapshot());
    }

    @Test
    @DisplayName("T-113 the snapshot does not change when the run does, and its steps are unmodifiable")
    void snapshotIsDetached() {
        Run run = new Run("run-1", "req-1", DEFINITION);
        RunSnapshot before = run.snapshot();

        run.claim("w1", 1);

        assertThat(before.steps().get(0).status()).isEqualTo(PENDING);
        assertThat(before.version()).isZero();
        assertThatThrownBy(() -> before.steps().add(before.steps().get(0)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    static Stream<Arguments> brokenSnapshots() {
        return Stream.of(
                broken("a step of the definition is missing", steps -> steps.subList(0, 3)),
                broken("a step not in the definition", steps -> append(steps, step("e", PENDING, 0, null))),
                broken("a step appears twice", steps -> append(steps.subList(0, 3), step("c", PENDING, 0, null))),
                broken("a status is missing", steps -> with(steps, step("a", null, 0, null))),
                broken("I-1 attemptCount below 0", steps -> with(steps, step("a", PENDING, -1, null))),
                broken("I-1 attemptCount above maxAttempts", steps -> with(steps, step("a", IN_PROGRESS, 2, "w"))),
                broken("I-2 in_progress with no attempt", steps -> with(steps, step("a", IN_PROGRESS, 0, null))),
                broken("I-3 pending with no attempts left", steps -> with(steps, step("a", PENDING, 1, "w"))),
                broken("I-4 succeeded with a dependency not succeeded",
                        steps -> with(steps, step("b", SUCCEEDED, 1, "w"))),
                broken("I-4 in_progress with a dependency not succeeded",
                        steps -> with(steps, step("b", IN_PROGRESS, 1, "w"))),
                // a fails, but its dependents b and c stay pending instead of blocked.
                broken("I-5 pending with a failed dependency", steps -> with(steps, step("a", FAILED, 1, "w"))),
                broken("I-6 blocked with an attempt", steps -> with(with(with(with(steps,
                        step("a", FAILED, 1, "w")), step("b", BLOCKED, 0, null)),
                        step("c", BLOCKED, 1, "w")), step("d", BLOCKED, 0, null))),
                broken("blocked with no failed or blocked dependency", steps -> with(steps, step("c", BLOCKED, 0, null))),
                broken("blocked with no dependencies at all", steps -> with(steps, step("a", BLOCKED, 0, null))),
                broken("failed with attempts left", steps -> with(with(with(steps,
                        step("a", SUCCEEDED, 1, "w")), step("b", FAILED, 1, "w")), step("d", BLOCKED, 0, null))),
                broken("failed with a dependency not succeeded", steps -> with(with(steps,
                        step("a", IN_PROGRESS, 1, "w")), step("c", FAILED, 1, "w"))),
                broken("pending after a retry with a dependency not succeeded",
                        steps -> with(steps, step("b", PENDING, 1, "w"))),
                broken("succeeded with no attempt", steps -> with(steps, step("a", SUCCEEDED, 0, null))),
                broken("an attempt with no worker", steps -> with(steps, step("a", IN_PROGRESS, 1, null))),
                broken("a worker with no attempt", steps -> with(steps, step("a", PENDING, 0, "w"))));
    }

    @ParameterizedTest(name = "T-114 restore rejects stored state where {0}")
    @MethodSource("brokenSnapshots")
    void restoreRejectsBrokenState(String description, UnaryOperator<List<RunSnapshot.Step>> breakSteps) {
        RunSnapshot good = new Run("run-1", "req-1", DEFINITION).snapshot();
        RunSnapshot bad = new RunSnapshot(good.runId(), good.requestId(), good.definition(), good.version(),
                breakSteps.apply(new ArrayList<>(good.steps())));

        assertThatThrownBy(() -> Run.restore(bad))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("run-1");
    }

    @Test
    @DisplayName("T-114 restore rejects a negative version, a blank runId or requestId, and a missing definition")
    void restoreRejectsBrokenIdentity() {
        RunSnapshot good = new Run("run-1", "req-1", DEFINITION).snapshot();

        assertThatThrownBy(() -> Run.restore(
                new RunSnapshot("run-1", "req-1", DEFINITION, -1, good.steps())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Run.restore(
                new RunSnapshot(" ", "req-1", DEFINITION, 0, good.steps())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Run.restore(
                new RunSnapshot("run-1", null, DEFINITION, 0, good.steps())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Run.restore(
                new RunSnapshot("run-1", "req-1", null, 0, good.steps())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("run-1");
    }

    /** Restores the run's snapshot and checks it matches the run in every way the oracle can see. */
    private static Run assertRestoresEqual(Run run) {
        Run restored = Run.restore(run.snapshot());

        assertThat(restored.snapshot()).isEqualTo(run.snapshot());
        assertThat(restored.summary()).isEqualTo(run.summary());
        assertThat(restored.readyStepIds()).isEqualTo(run.readyStepIds());
        assertThat(restored.version()).isEqualTo(run.version());
        ReadinessOracle.assertInvariants(restored, DEFINITION);
        for (StepDefinition step : DEFINITION.steps()) {
            assertThat(restored.unmetDependencies(step.stepId())).isEqualTo(run.unmetDependencies(step.stepId()));
        }
        return restored;
    }

    private static Arguments broken(String description, UnaryOperator<List<RunSnapshot.Step>> breakSteps) {
        return Arguments.of(description, breakSteps);
    }

    private static RunSnapshot.Step step(String stepId, StepStatus status, int attemptCount, String lastWorkerId) {
        return new RunSnapshot.Step(stepId, status, attemptCount, lastWorkerId);
    }

    /** Replaces the step with the same stepId. */
    private static List<RunSnapshot.Step> with(List<RunSnapshot.Step> steps, RunSnapshot.Step replacement) {
        List<RunSnapshot.Step> copy = new ArrayList<>(steps);
        copy.replaceAll(step -> step.stepId().equals(replacement.stepId()) ? replacement : step);
        return copy;
    }

    private static List<RunSnapshot.Step> append(List<RunSnapshot.Step> steps, RunSnapshot.Step extra) {
        List<RunSnapshot.Step> copy = new ArrayList<>(steps);
        copy.add(extra);
        return copy;
    }
}
