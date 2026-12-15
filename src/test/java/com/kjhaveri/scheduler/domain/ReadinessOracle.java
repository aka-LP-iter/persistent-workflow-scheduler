package com.kjhaveri.scheduler.domain;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The full scan that the ready set replaces (design §5, D-054), and the state-machine invariants a run
 * must keep after every operation (I-1 to I-11). Kept independent of {@link Run}'s own bookkeeping so it can
 * check it. Public so the {@code application} tests (T-103) can use it; it is test code only.
 */
public final class ReadinessOracle {

    private ReadinessOracle() {
    }

    /** Steps that are pending and whose dependencies have all succeeded, in claim order (R-1, R-3). */
    public static List<String> runnableStepIds(Run run, WorkflowDefinition definition) {
        Map<String, StepStatus> statuses = statuses(run);
        return definition.steps().stream()
                .filter(step -> statuses.get(step.stepId()) == StepStatus.PENDING)
                .filter(step -> step.dependencies().stream()
                        .allMatch(dependency -> statuses.get(dependency) == StepStatus.SUCCEEDED))
                .sorted(Comparator.comparingInt(StepDefinition::priority).reversed()
                        .thenComparing(StepDefinition::stepId))
                .map(StepDefinition::stepId)
                .toList();
    }

    /** I-1 to I-8, I-10 and I-11 (state-machine §4). */
    public static void assertInvariants(Run run, WorkflowDefinition definition) {
        Map<String, RunSummary.Step> steps = run.summary().steps().stream()
                .collect(Collectors.toMap(RunSummary.Step::stepId, Function.identity()));
        Map<String, StepStatus> statuses = statuses(run);

        for (StepDefinition step : definition.steps()) {
            RunSummary.Step state = steps.get(step.stepId());
            String id = step.stepId();
            assertThat(state.attemptCount()).as("I-1 %s", id).isBetween(0, step.maxAttempts());
            if (state.status() == StepStatus.IN_PROGRESS) {
                // I-7: a step state holds one worker and one attempt, so I-2 also covers it.
                assertThat(state.attemptCount()).as("I-2 %s", id).isGreaterThanOrEqualTo(1);
                assertThat(state.lastWorkerId()).as("I-2 %s", id).isNotNull();
            }
            if (state.status() == StepStatus.PENDING) {
                assertThat(state.attemptCount()).as("I-3 %s", id).isLessThan(step.maxAttempts());
            }
            if (state.status() == StepStatus.IN_PROGRESS || state.status() == StepStatus.SUCCEEDED) {
                assertThat(step.dependencies()).as("I-4 %s", id)
                        .allMatch(dependency -> statuses.get(dependency) == StepStatus.SUCCEEDED);
            }
            if (step.dependencies().stream().anyMatch(
                    dependency -> statuses.get(dependency) == StepStatus.FAILED
                            || statuses.get(dependency) == StepStatus.BLOCKED)) {
                assertThat(state.status()).as("I-5 %s", id).isEqualTo(StepStatus.BLOCKED);
            }
            if (state.status() == StepStatus.BLOCKED) {
                assertThat(state.attemptCount()).as("I-6 %s", id).isZero();
            }
            long unmet = step.dependencies().stream()
                    .filter(dependency -> statuses.get(dependency) != StepStatus.SUCCEEDED)
                    .count();
            assertThat(run.unmetDependencies(id)).as("I-11 %s", id).isEqualTo(unmet);
        }
        RunStatus expectedRunStatus = runStatusOf(statuses);
        assertThat(run.status()).as("I-8 status").isEqualTo(expectedRunStatus);
        assertThat(run.summary().runStatus()).as("I-8 summary").isEqualTo(expectedRunStatus);
        assertThat(run.readyStepIds()).as("I-10 ready set").isEqualTo(runnableStepIds(run, definition));
        assertThat(run.hasRunnableSteps()).isEqualTo(!run.readyStepIds().isEmpty());
    }

    /**
     * I-9: the run still has its starting identity and exactly the definition's steps. The snapshot itself is an
     * immutable record built only by the validator (D-042), so the step set is what could drift.
     */
    public static void assertSnapshotUnchanged(Run run, WorkflowDefinition definition, String runId, String requestId) {
        RunSummary summary = run.summary();
        assertThat(run.runId()).as("I-9 runId").isEqualTo(runId);
        assertThat(run.requestId()).as("I-9 requestId").isEqualTo(requestId);
        assertThat(run.workflowName()).as("I-9 workflowName").isEqualTo(definition.workflowName());
        assertThat(summary.workflowName()).as("I-9 summary workflowName").isEqualTo(definition.workflowName());
        assertThat(summary.steps()).extracting(RunSummary.Step::stepId).as("I-9 step set")
                .containsExactlyElementsOf(definition.steps().stream().map(StepDefinition::stepId).sorted().toList());
    }

    /** State-machine §3, worked out from the step statuses alone. */
    static RunStatus runStatusOf(Map<String, StepStatus> statuses) {
        if (statuses.values().stream().allMatch(status -> status == StepStatus.SUCCEEDED)) {
            return RunStatus.SUCCEEDED;
        }
        boolean canProgress = statuses.values().stream()
                .anyMatch(status -> status == StepStatus.PENDING || status == StepStatus.IN_PROGRESS);
        return canProgress ? RunStatus.RUNNING : RunStatus.FAILED;
    }

    private static Map<String, StepStatus> statuses(Run run) {
        return run.summary().steps().stream()
                .collect(Collectors.toMap(RunSummary.Step::stepId, RunSummary.Step::status));
    }
}
