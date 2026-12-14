package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RunTest {

    private final Run run = new Run("run-1", "req-1", workflow("wf", "b", "a", "B"));

    @Test
    @DisplayName("T-36 a new run has every step pending, never attempted or claimed, sorted by stepId")
    void summaryOfNewRun() {
        assertThat(run.summary()).isEqualTo(new RunSummary("run-1", "wf", RunStatus.RUNNING, List.of(
                new RunSummary.Step("B", StepStatus.PENDING, 0, null),
                new RunSummary.Step("a", StepStatus.PENDING, 0, null),
                new RunSummary.Step("b", StepStatus.PENDING, 0, null))));
    }

    @Test
    @DisplayName("a new run is running and knows its ids and workflow name")
    void newRun() {
        assertThat(run.status()).isEqualTo(RunStatus.RUNNING);
        assertThat(run.runId()).isEqualTo("run-1");
        assertThat(run.requestId()).isEqualTo("req-1");
        assertThat(run.workflowName()).isEqualTo("wf");
    }

    @Test
    @DisplayName("the steps of a summary are unmodifiable")
    void summaryStepsAreUnmodifiable() {
        assertThat(run.summary().steps()).isUnmodifiable();
    }

    private static WorkflowDefinition workflow(String workflowName, String... stepIds) {
        List<StepDefinitionDraft> steps = List.of(stepIds).stream()
                .map(stepId -> new StepDefinitionDraft(stepId, 1, 1, List.of()))
                .toList();
        return new DefinitionValidator().validate(new WorkflowDefinitionDraft(workflowName, steps));
    }
}
