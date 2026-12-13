package com.kjhaveri.scheduler.domain;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static com.kjhaveri.scheduler.domain.DetailCode.DUPLICATE_STEP_ID;
import static com.kjhaveri.scheduler.domain.DetailCode.EMPTY_STEPS;
import static com.kjhaveri.scheduler.domain.DetailCode.INVALID_CHARACTER;
import static com.kjhaveri.scheduler.domain.DetailCode.INVALID_MAX_ATTEMPTS;
import static com.kjhaveri.scheduler.domain.DetailCode.PRIORITY_REQUIRED;
import static com.kjhaveri.scheduler.domain.DetailCode.STEP_ID_REQUIRED;
import static com.kjhaveri.scheduler.domain.DetailCode.WORKFLOW_NAME_REQUIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

class DefinitionValidatorTest {

    private final DefinitionValidator validator = new DefinitionValidator();

    // --- Workflow level ---

    @ParameterizedTest(name = "T-11 workflowName [{0}] is WORKFLOW_NAME_REQUIRED only")
    @NullSource
    @ValueSource(strings = {"", "  ", "\t"})
    void missingWorkflowName(String workflowName) {
        assertProblems(new WorkflowDefinitionDraft(workflowName, List.of(step("a"))),
                tuple(WORKFLOW_NAME_REQUIRED, "workflowName"));
    }

    @Test
    @DisplayName("T-12 missing or empty steps is EMPTY_STEPS")
    void emptySteps() {
        assertProblems(new WorkflowDefinitionDraft("wf", null), tuple(EMPTY_STEPS, "steps"));
        assertProblems(workflow(), tuple(EMPTY_STEPS, "steps"));
    }

    // --- Step fields ---

    @ParameterizedTest(name = "T-13 stepId [{0}] is STEP_ID_REQUIRED only")
    @NullSource
    @ValueSource(strings = {"", "  "})
    void missingStepId(String stepId) {
        assertProblems(workflow(step("a"), step(stepId)), tuple(STEP_ID_REQUIRED, "steps[1].stepId"));
    }

    @Test
    @DisplayName("T-13 null element in steps is reported like an empty step")
    void nullStep() {
        assertProblems(workflow(step("a"), null),
                tuple(STEP_ID_REQUIRED, "steps[1].stepId"),
                tuple(PRIORITY_REQUIRED, "steps[1].priority"),
                tuple(INVALID_MAX_ATTEMPTS, "steps[1].maxAttempts"));
    }

    @Test
    @DisplayName("T-14 duplicate stepId is reported on the second and each later occurrence")
    void duplicateStepId() {
        assertProblems(workflow(step("a"), step("a")), tuple(DUPLICATE_STEP_ID, "steps[1].stepId"));
        assertProblems(workflow(step("a"), step("b"), step("a"), step("a")),
                tuple(DUPLICATE_STEP_ID, "steps[2].stepId"),
                tuple(DUPLICATE_STEP_ID, "steps[3].stepId"));
    }

    @ParameterizedTest(name = "T-15 maxAttempts [{0}] is INVALID_MAX_ATTEMPTS")
    @NullSource
    @ValueSource(ints = {0, -1})
    void invalidMaxAttempts(Integer maxAttempts) {
        assertProblems(workflow(new StepDefinitionDraft("a", 1, maxAttempts, List.of())),
                tuple(INVALID_MAX_ATTEMPTS, "steps[0].maxAttempts"));
    }

    @Test
    @DisplayName("T-16 missing priority is PRIORITY_REQUIRED")
    void missingPriority() {
        assertProblems(workflow(new StepDefinitionDraft("a", null, 1, List.of())),
                tuple(PRIORITY_REQUIRED, "steps[0].priority"));
    }

    @Test
    @DisplayName("T-22 negative priority is accepted")
    void negativePriority() {
        WorkflowDefinition definition = validator.validate(
                workflow(new StepDefinitionDraft("a", -5, 1, List.of())));

        assertThat(definition.steps()).extracting(StepDefinition::priority).containsExactly(-5);
    }

    // --- Allowed characters ---

    @ParameterizedTest(name = "T-27 [{0}] is INVALID_CHARACTER in workflowName and stepId")
    @ValueSource(strings = {"a/b", "a\\b", " a", "a ", "a\tb", "a\n", "café", ".", ".."})
    void invalidCharacters(String value) {
        assertProblems(new WorkflowDefinitionDraft(value, List.of(step(value))),
                tuple(INVALID_CHARACTER, "workflowName"),
                tuple(INVALID_CHARACTER, "steps[0].stepId"));
    }

    @ParameterizedTest(name = "T-27 [{0}] is accepted unchanged")
    @ValueSource(strings = {"my workflow", "a  b", "v1.2", "...", "-", "_",
            "ABCDEFGHIJKLMNOPQRSTUVWXYZ abcdefghijklmnopqrstuvwxyz 0123456789.-_"})
    void allowedCharacters(String value) {
        WorkflowDefinition definition = validator.validate(
                new WorkflowDefinitionDraft(value, List.of(step(value))));

        assertThat(definition.workflowName()).isEqualTo(value);
        assertThat(definition.steps()).extracting(StepDefinition::stepId).containsExactly(value);
    }

    // --- Result ---

    @Test
    @DisplayName("a valid draft becomes an unmodifiable definition with steps in request order")
    void validDraft() {
        WorkflowDefinition definition = validator.validate(workflow(
                new StepDefinitionDraft("b", 3, 2, null),
                new StepDefinitionDraft("a", 1, 1, List.of("b"))));

        assertThat(definition.workflowName()).isEqualTo("wf");
        assertThat(definition.steps()).extracting(StepDefinition::stepId).containsExactly("b", "a");
        assertThat(definition.steps().get(0).dependencies()).isEmpty();
        assertThat(definition.steps().get(1).dependencies()).containsExactly("b");
        assertThat(definition.steps()).isUnmodifiable();
        assertThat(definition.steps().get(1).dependencies()).isUnmodifiable();
    }

    @Test
    @DisplayName("the exception carries INVALID_WORKFLOW_DEFINITION and the number of problems")
    void exceptionCodeAndMessage() {
        assertThat(rejectionOf(workflow()).code()).isEqualTo(ErrorCode.INVALID_WORKFLOW_DEFINITION);
        assertThat(rejectionOf(workflow())).hasMessage("Workflow definition has 1 problem");
        assertThat(rejectionOf(workflow((StepDefinitionDraft) null))).hasMessage("Workflow definition has 3 problems");
    }

    // --- Helpers ---

    private static StepDefinitionDraft step(String stepId, String... dependencies) {
        return new StepDefinitionDraft(stepId, 1, 1, Arrays.asList(dependencies));
    }

    private static WorkflowDefinitionDraft workflow(StepDefinitionDraft... steps) {
        return new WorkflowDefinitionDraft("wf", Arrays.asList(steps));
    }

    private DomainException rejectionOf(WorkflowDefinitionDraft draft) {
        DomainException exception = catchThrowableOfType(DomainException.class, () -> validator.validate(draft));
        assertThat(exception).as("draft should be rejected").isNotNull();
        return exception;
    }

    /** Asserts the exact (code, field) pairs, in order. */
    private void assertProblems(WorkflowDefinitionDraft draft, Tuple... expected) {
        assertThat(rejectionOf(draft).details())
                .extracting(ErrorDetail::code, ErrorDetail::field)
                .containsExactly(expected);
    }
}
