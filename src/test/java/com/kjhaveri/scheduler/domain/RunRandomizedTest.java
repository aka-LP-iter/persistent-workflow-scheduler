package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

/**
 * T-104: random valid DAGs driven by random claims and completions, valid and invalid, with every invariant
 * (I-1 to I-11, and the ready set against the full scan) checked after each operation. Each seed is fixed, so a
 * failing seed, shown in the test name, replays exactly.
 */
class RunRandomizedTest {

    private static final int SEEDS = 200;
    /** Enough for 40 steps of 3 attempts many times over; a run still going after this never finishes. */
    private static final int OPERATION_BUDGET = 10_000;
    private static final List<String> WORKERS = List.of("worker-a", "worker-b", "worker-c");
    private static final String RUN_ID = "run-1";
    private static final String REQUEST_ID = "req-1";

    static LongStream seeds() {
        return LongStream.rangeClosed(1, SEEDS);
    }

    @ParameterizedTest(name = "T-104 seed {0}: invariants hold after every operation")
    @MethodSource("seeds")
    void invariantsHoldAfterEveryOperation(long seed) {
        simulate(seed);
    }

    @Test
    @DisplayName("T-104 the generator reaches both a succeeded run and a failed run with blocked steps")
    void generatorReachesBothEndings() {
        int succeeded = 0;
        int failedWithBlocked = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            RunSummary end = simulate(seed);
            if (end.runStatus() == RunStatus.SUCCEEDED) {
                succeeded++;
            }
            if (end.runStatus() == RunStatus.FAILED
                    && end.steps().stream().anyMatch(step -> step.status() == StepStatus.BLOCKED)) {
                failedWithBlocked++;
            }
        }
        assertThat(succeeded).as("seeds ending succeeded").isPositive();
        assertThat(failedWithBlocked).as("seeds ending failed with blocked steps").isPositive();
    }

    /** Runs one seed to the end and returns the final summary. */
    private static RunSummary simulate(long seed) {
        Random random = new Random(seed);
        WorkflowDefinition definition = randomWorkflow(random);
        Run run = new Run(RUN_ID, REQUEST_ID, definition);
        check(run, definition);

        for (int operation = 0; operation < OPERATION_BUDGET; operation++) {
            if (run.status() != RunStatus.RUNNING) {
                return run.summary();
            }
            List<RunSummary.Step> inProgress = run.summary().steps().stream()
                    .filter(step -> step.status() == StepStatus.IN_PROGRESS)
                    .toList();
            int choice = random.nextInt(10);
            if (choice < 4 || inProgress.isEmpty() && choice < 8) {
                run.claim(pick(random, WORKERS), 1 + random.nextInt(4));
            } else if (choice < 8) {
                RunSummary.Step step = pick(random, inProgress);
                CompletionResult result = random.nextInt(10) < 7 ? CompletionResult.SUCCESS : CompletionResult.FAIL;
                run.complete(step.stepId(), step.lastWorkerId(), step.attemptCount(), result);
            } else {
                rejectedCompletionChangesNothing(run, random, inProgress);
            }
            check(run, definition);
        }
        return fail("seed %d: the run was still running after %d operations", seed, OPERATION_BUDGET);
    }

    /** A completion with a wrong worker, a wrong attempt, or of a step not in progress throws and changes nothing. */
    private static void rejectedCompletionChangesNothing(Run run, Random random, List<RunSummary.Step> inProgress) {
        RunSummary before = run.summary();
        long versionBefore = run.version();
        CompletionResult result = random.nextBoolean() ? CompletionResult.SUCCESS : CompletionResult.FAIL;
        int kind = inProgress.isEmpty() ? 2 : random.nextInt(3);

        if (kind == 0) {
            RunSummary.Step step = pick(random, inProgress);
            String otherWorker = WORKERS.stream().filter(worker -> !worker.equals(step.lastWorkerId()))
                    .toList().get(random.nextInt(WORKERS.size() - 1));
            assertThatThrownBy(() -> run.complete(step.stepId(), otherWorker, step.attemptCount(), result))
                    .isInstanceOfSatisfying(DomainException.class,
                            error -> assertThat(error.code()).isEqualTo(ErrorCode.WORKER_MISMATCH));
        } else if (kind == 1) {
            RunSummary.Step step = pick(random, inProgress);
            int wrongAttempt = step.attemptCount() == 1 ? 2 : step.attemptCount() - 1;
            assertThatThrownBy(() -> run.complete(step.stepId(), step.lastWorkerId(), wrongAttempt, result))
                    .isInstanceOfSatisfying(DomainException.class,
                            error -> assertThat(error.code()).isEqualTo(ErrorCode.ATTEMPT_MISMATCH));
        } else {
            List<RunSummary.Step> notInProgress = before.steps().stream()
                    .filter(step -> step.status() != StepStatus.IN_PROGRESS)
                    .toList();
            if (notInProgress.isEmpty()) {
                return;
            }
            RunSummary.Step step = pick(random, notInProgress);
            int attempt = Math.max(1, step.attemptCount());
            assertThatThrownBy(() -> run.complete(step.stepId(), pick(random, WORKERS), attempt, result))
                    .isInstanceOfSatisfying(DomainException.class,
                            error -> assertThat(error.code()).isEqualTo(ErrorCode.STEP_NOT_IN_PROGRESS));
        }
        assertThat(run.version()).as("version after a rejected completion").isEqualTo(versionBefore);
        assertThat(run.summary()).as("summary after a rejected completion").isEqualTo(before);
    }

    /** Also T-113: the run's stored state restores to an equal run after every operation (D-072). */
    private static void check(Run run, WorkflowDefinition definition) {
        ReadinessOracle.assertInvariants(run, definition);
        ReadinessOracle.assertSnapshotUnchanged(run, definition, RUN_ID, REQUEST_ID);

        Run restored = Run.restore(run.snapshot());
        assertThat(restored.snapshot()).as("T-113 snapshot after restore").isEqualTo(run.snapshot());
        assertThat(restored.readyStepIds()).as("T-113 ready set after restore").isEqualTo(run.readyStepIds());
        ReadinessOracle.assertInvariants(restored, definition);
    }

    /**
     * 2 to 40 steps; each depends on a random subset of earlier steps, so the graph is acyclic. Priorities 0 to 5,
     * so ties are common; maxAttempts 1 to 3. Built through the validator, like every definition (D-042).
     */
    private static WorkflowDefinition randomWorkflow(Random random) {
        int stepCount = 2 + random.nextInt(39);
        double dependencyChance = random.nextDouble() * 0.3;
        List<String> stepIds = new ArrayList<>();
        List<StepDefinitionDraft> steps = new ArrayList<>();
        for (int i = 0; i < stepCount; i++) {
            String stepId = "s%02d".formatted(i);
            List<String> dependencies = stepIds.stream()
                    .filter(earlier -> random.nextDouble() < dependencyChance)
                    .toList();
            steps.add(TestWorkflows.stepWithAttempts(stepId, random.nextInt(6), 1 + random.nextInt(3),
                    dependencies.toArray(String[]::new)));
            stepIds.add(stepId);
        }
        // Shuffled, so the definition order is not the dependency order.
        Collections.shuffle(steps, random);
        return TestWorkflows.workflow(steps.toArray(StepDefinitionDraft[]::new));
    }

    private static <T> T pick(Random random, List<T> items) {
        return items.get(random.nextInt(items.size()));
    }
}
