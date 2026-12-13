package com.kjhaveri.scheduler.domain;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.kjhaveri.scheduler.domain.DetailCode.DEPENDENCY_CYCLE;
import static com.kjhaveri.scheduler.domain.DetailCode.DUPLICATE_STEP_ID;
import static com.kjhaveri.scheduler.domain.DetailCode.EMPTY_STEPS;
import static com.kjhaveri.scheduler.domain.DetailCode.INVALID_CHARACTER;
import static com.kjhaveri.scheduler.domain.DetailCode.INVALID_MAX_ATTEMPTS;
import static com.kjhaveri.scheduler.domain.DetailCode.LIMIT_EXCEEDED;
import static com.kjhaveri.scheduler.domain.DetailCode.PRIORITY_REQUIRED;
import static com.kjhaveri.scheduler.domain.DetailCode.SELF_DEPENDENCY;
import static com.kjhaveri.scheduler.domain.DetailCode.STEP_ID_REQUIRED;
import static com.kjhaveri.scheduler.domain.DetailCode.UNKNOWN_DEPENDENCY;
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

    // --- Dependencies ---

    @Test
    @DisplayName("T-17 dependency on a step not in the definition is UNKNOWN_DEPENDENCY")
    void unknownDependency() {
        assertProblems(workflow(step("a"), step("b", "a", "ghost")),
                tuple(UNKNOWN_DEPENDENCY, "steps[1].dependencies[1]"));
    }

    @Test
    @DisplayName("T-17 null and blank dependencies are UNKNOWN_DEPENDENCY, even next to a step without an id")
    void nullAndBlankDependencies() {
        assertProblems(workflow(step("a", null, " ")),
                tuple(UNKNOWN_DEPENDENCY, "steps[0].dependencies[0]"),
                tuple(UNKNOWN_DEPENDENCY, "steps[0].dependencies[1]"));
        assertProblems(workflow(step(" "), step("a", " ")),
                tuple(STEP_ID_REQUIRED, "steps[0].stepId"),
                tuple(UNKNOWN_DEPENDENCY, "steps[1].dependencies[0]"));
    }

    @Test
    @DisplayName("T-17 the same bad dependency repeated in one step is reported once, at its first position")
    void repeatedUnknownDependency() {
        assertProblems(workflow(step("a"), step("b", "a", "ghost", "ghost", null, null)),
                tuple(UNKNOWN_DEPENDENCY, "steps[1].dependencies[1]"),
                tuple(UNKNOWN_DEPENDENCY, "steps[1].dependencies[3]"));
    }

    @Test
    @DisplayName("T-17 dependency on a step whose id has a bad character is not also UNKNOWN_DEPENDENCY")
    void dependencyOnBadlyNamedStep() {
        assertProblems(workflow(step("a/b"), step("c", "a/b")),
                tuple(INVALID_CHARACTER, "steps[0].stepId"));
    }

    @Test
    @DisplayName("T-18 a step that depends on itself is SELF_DEPENDENCY only, reported once")
    void selfDependency() {
        assertProblems(workflow(step("a", "a")), tuple(SELF_DEPENDENCY, "steps[0].dependencies[0]"));
        assertProblems(workflow(step("a"), step("b", "a", "b", "b")),
                tuple(SELF_DEPENDENCY, "steps[1].dependencies[1]"));
    }

    @Test
    @DisplayName("T-21 duplicate dependencies are stored once, in order of first occurrence")
    void duplicateDependencies() {
        WorkflowDefinition definition = validator.validate(
                workflow(step("a"), step("b"), step("c"), step("d", "c", "a", "c", "b", "a")));

        assertThat(definition.steps().get(3).dependencies()).containsExactly("c", "a", "b");
    }

    @Test
    @DisplayName("a dependency on a step listed later is valid")
    void dependencyOnLaterStep() {
        assertThat(validator.validate(workflow(step("a", "b"), step("b"))).steps()).hasSize(2);
    }

    // --- Cycles ---

    @Test
    @DisplayName("T-14 duplicate stepId plus a cycle reports no DEPENDENCY_CYCLE")
    void duplicateStepIdSkipsCycleDetection() {
        assertProblems(workflow(step("a", "b"), step("b", "a"), step("a")),
                tuple(DUPLICATE_STEP_ID, "steps[2].stepId"));
    }

    @Test
    @DisplayName("T-19 cycles of two and three steps are DEPENDENCY_CYCLE")
    void simpleCycles() {
        assertProblems(workflow(step("a", "b"), step("b", "a")), tuple(DEPENDENCY_CYCLE, null));
        assertProblems(workflow(step("a", "c"), step("b", "a"), step("c", "b")), tuple(DEPENDENCY_CYCLE, null));
    }

    @Test
    @DisplayName("T-19 a cycle not reachable from any root is found, and the message lists the steps in or behind it")
    void unreachableCycle() {
        WorkflowDefinitionDraft draft = workflow(
                step("root"), step("leaf", "root"), step("y", "x"), step("x", "y"), step("behind", "x"));

        assertProblems(draft, tuple(DEPENDENCY_CYCLE, null));
        assertThat(rejectionOf(draft).details().getFirst().message()).endsWith(": y, x, behind");
    }

    @Test
    @DisplayName("T-26 a diamond is not a cycle")
    void diamond() {
        WorkflowDefinition definition = validator.validate(
                workflow(step("a"), step("b", "a"), step("c", "a"), step("d", "b", "c")));

        assertThat(definition.steps()).hasSize(4);
    }

    // --- Several problems ---

    @Test
    @DisplayName("T-20 different problems are all reported, in request order, with the cycle last")
    void severalProblems() {
        assertProblems(new WorkflowDefinitionDraft(null, List.of(
                        step("a", "b"),
                        new StepDefinitionDraft("b", null, 0, List.of("ghost", "a", "b")),
                        step("a b/"))),
                tuple(WORKFLOW_NAME_REQUIRED, "workflowName"),
                tuple(PRIORITY_REQUIRED, "steps[1].priority"),
                tuple(INVALID_MAX_ATTEMPTS, "steps[1].maxAttempts"),
                tuple(UNKNOWN_DEPENDENCY, "steps[1].dependencies[0]"),
                tuple(SELF_DEPENDENCY, "steps[1].dependencies[2]"),
                tuple(INVALID_CHARACTER, "steps[2].stepId"),
                tuple(DEPENDENCY_CYCLE, null));
    }

    // --- Limits ---

    @Test
    @DisplayName("T-23 exactly at every limit is accepted")
    void atTheLimits() {
        List<StepDefinitionDraft> steps = steps(999);
        steps.add(new StepDefinitionDraft("x".repeat(128), 1, 1, stepIds(999)));

        WorkflowDefinition definition = validator.validate(new WorkflowDefinitionDraft("w".repeat(128), steps));

        assertThat(definition.steps()).hasSize(1_000);
    }

    @Test
    @DisplayName("T-23 1,001 steps is LIMIT_EXCEEDED")
    void tooManySteps() {
        assertProblems(new WorkflowDefinitionDraft("wf", steps(1_001)), tuple(LIMIT_EXCEEDED, "steps"));
    }

    @Test
    @DisplayName("T-23 1,000 distinct dependencies are within the limit, 1,001 are LIMIT_EXCEEDED")
    void tooManyDependencies() {
        // More than 1,000 other steps are needed to list 1,001 valid dependencies, so "steps" is over the limit too.
        List<StepDefinitionDraft> atLimit = steps(1_001);
        atLimit.add(new StepDefinitionDraft("last", 1, 1, stepIds(1_000)));
        assertProblems(new WorkflowDefinitionDraft("wf", atLimit), tuple(LIMIT_EXCEEDED, "steps"));

        List<StepDefinitionDraft> overLimit = steps(1_001);
        overLimit.add(new StepDefinitionDraft("last", 1, 1, stepIds(1_001)));
        assertProblems(new WorkflowDefinitionDraft("wf", overLimit),
                tuple(LIMIT_EXCEEDED, "steps"),
                tuple(LIMIT_EXCEEDED, "steps[1001].dependencies"));
    }

    @Test
    @DisplayName("T-23 1,001 dependency entries with 1,000 or fewer distinct are accepted")
    void manyRepeatedDependencies() {
        WorkflowDefinition definition = validator.validate(
                workflow(step("a"), new StepDefinitionDraft("b", 1, 1, Collections.nCopies(1_001, "a"))));

        assertThat(definition.steps().get(1).dependencies()).containsExactly("a");
    }

    @Test
    @DisplayName("T-23 a 129-character workflowName or stepId is LIMIT_EXCEEDED")
    void tooLongNames() {
        String tooLong = "x".repeat(129);

        assertProblems(new WorkflowDefinitionDraft(tooLong, List.of(step(tooLong), step("a", tooLong))),
                tuple(LIMIT_EXCEEDED, "workflowName"),
                tuple(LIMIT_EXCEEDED, "steps[0].stepId"));
    }

    @Test
    @DisplayName("T-23 exceeding a limit does not hide other problems, and no message repeats a very long stepId")
    void limitPlusOtherProblems() {
        String veryLong = "x".repeat(100_000) + "/";
        WorkflowDefinitionDraft draft = workflow(
                step(veryLong, veryLong, "ghost"), new StepDefinitionDraft(veryLong, null, 0, null));

        assertProblems(draft,
                tuple(INVALID_CHARACTER, "steps[0].stepId"),
                tuple(LIMIT_EXCEEDED, "steps[0].stepId"),
                tuple(SELF_DEPENDENCY, "steps[0].dependencies[0]"),
                tuple(UNKNOWN_DEPENDENCY, "steps[0].dependencies[1]"),
                tuple(INVALID_CHARACTER, "steps[1].stepId"),
                tuple(LIMIT_EXCEEDED, "steps[1].stepId"),
                tuple(DUPLICATE_STEP_ID, "steps[1].stepId"),
                tuple(PRIORITY_REQUIRED, "steps[1].priority"),
                tuple(INVALID_MAX_ATTEMPTS, "steps[1].maxAttempts"));
        assertThat(rejectionOf(draft).details()).extracting(ErrorDetail::message)
                .allSatisfy(message -> assertThat(message).hasSizeLessThan(200));
    }

    @Test
    @DisplayName("T-23 more than 100 problems returns the first 100 and the total in the message")
    void moreThanOneHundredProblems() {
        DomainException exception = rejectionOf(
                new WorkflowDefinitionDraft("wf", Collections.nCopies(40, null)));

        assertThat(exception.details()).hasSize(100);
        assertThat(exception.details().getLast().field()).isEqualTo("steps[33].stepId");
        assertThat(exception).hasMessage("Workflow definition has 120 problems; the first 100 are listed");
    }

    @Test
    @DisplayName("T-23 exactly 100 problems are all returned")
    void exactlyOneHundredProblems() {
        List<StepDefinitionDraft> steps = stepIds(100).stream()
                .map(stepId -> new StepDefinitionDraft(stepId, null, 1, null))
                .toList();

        DomainException exception = rejectionOf(new WorkflowDefinitionDraft("wf", steps));

        assertThat(exception.details()).hasSize(100);
        assertThat(exception).hasMessage("Workflow definition has 100 problems");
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

    /** {@code s0}, {@code s1}, ... */
    private static List<String> stepIds(int count) {
        return IntStream.range(0, count).mapToObj(i -> "s" + i).toList();
    }

    private static List<StepDefinitionDraft> steps(int count) {
        return stepIds(count).stream().map(stepId -> step(stepId)).collect(Collectors.toCollection(ArrayList::new));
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
