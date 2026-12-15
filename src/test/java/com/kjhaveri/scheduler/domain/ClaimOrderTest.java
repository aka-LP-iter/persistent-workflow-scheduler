package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimOrderTest {

    @Test
    @DisplayName("T-41 higher priority comes first, and equal priority goes by stepId")
    void priorityThenStepId() {
        List<StepDefinition> sorted = sort(step("b", 1), step("a", 1), step("z", 5), step("c", -2));

        assertThat(sorted).extracting(StepDefinition::stepId).containsExactly("z", "a", "b", "c");
    }

    @Test
    @DisplayName("T-50 stepIds a10, a2, B at equal priority sort by String.compareTo: B, a10, a2")
    void lexicographicStepIds() {
        List<StepDefinition> sorted = sort(step("a2", 0), step("B", 0), step("a10", 0));

        assertThat(sorted).extracting(StepDefinition::stepId).containsExactly("B", "a10", "a2");
    }

    @Test
    @DisplayName("extreme priorities do not overflow")
    void extremePriorities() {
        List<StepDefinition> sorted = sort(step("min", Integer.MIN_VALUE), step("max", Integer.MAX_VALUE));

        assertThat(sorted).extracting(StepDefinition::stepId).containsExactly("max", "min");
    }

    @Test
    @DisplayName("distinct stepIds never compare equal, so a TreeSet sorted by it keeps every step")
    void distinctStepIdsNeverCompareEqual() {
        TreeSet<StepDefinition> set = new TreeSet<>(ClaimOrder.INSTANCE);
        set.add(step("a", 1));
        set.add(step("b", 1));

        assertThat(set).hasSize(2);
    }

    private static List<StepDefinition> sort(StepDefinition... steps) {
        return List.of(steps).stream().sorted(ClaimOrder.INSTANCE).toList();
    }

    private static StepDefinition step(String stepId, int priority) {
        // Built through the validator, the only allowed creator of definitions (D-042).
        return TestWorkflows.workflow(TestWorkflows.step(stepId, priority)).steps().getFirst();
    }

}
