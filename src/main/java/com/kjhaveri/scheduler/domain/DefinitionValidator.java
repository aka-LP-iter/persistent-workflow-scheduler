package com.kjhaveri.scheduler.domain;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns a draft into a {@link WorkflowDefinition}, or rejects it with every problem found (spec §4.1).
 * The order and format of the problems follow D-031 and D-046. Messages never repeat a client
 * value, so the size of the response stays bounded; {@code field} locates the problem.
 */
public final class DefinitionValidator {

    private static final int MAX_STEPS = 1_000;
    private static final int MAX_DEPENDENCIES_PER_STEP = 1_000;
    private static final int MAX_ID_LENGTH = 128;

    // Flat on purpose: a repeated group for the inner spaces would recurse on very long values.
    private static final Pattern ALLOWED_CHARACTERS = Pattern.compile("[A-Za-z0-9._ -]+");

    private static final StepDefinitionDraft EMPTY_STEP = new StepDefinitionDraft(null, null, null, null);

    private final CycleDetector cycleDetector = new CycleDetector();

    /** @throws DomainException with {@link ErrorCode#INVALID_WORKFLOW_DEFINITION} if the draft has any problem */
    public WorkflowDefinition validate(WorkflowDefinitionDraft draft) {
        List<StepDefinitionDraft> steps = withoutNulls(draft.steps());
        ValidationProblems problems = new ValidationProblems();

        checkWorkflowName(draft.workflowName(), problems);
        checkStepCount(steps, problems);
        Set<String> allStepIds = presentStepIds(steps);
        checkSteps(steps, allStepIds, problems);
        checkCycles(steps, allStepIds, problems);

        if (!problems.isEmpty()) {
            throw problems.toException();
        }
        return new WorkflowDefinition(draft.workflowName(), steps.stream().map(this::toDefinition).toList());
    }

    private static List<StepDefinitionDraft> withoutNulls(List<StepDefinitionDraft> steps) {
        if (steps == null) {
            return List.of();
        }
        return steps.stream().map(step -> step == null ? EMPTY_STEP : step).toList();
    }

    private static void checkWorkflowName(String workflowName, ValidationProblems problems) {
        if (isMissing(workflowName)) {
            problems.add(DetailCode.WORKFLOW_NAME_REQUIRED, "workflowName is required", "workflowName");
            return;
        }
        checkIdentifier(workflowName, "workflowName", problems);
    }

    private static void checkStepCount(List<StepDefinitionDraft> steps, ValidationProblems problems) {
        if (steps.isEmpty()) {
            problems.add(DetailCode.EMPTY_STEPS, "A workflow needs at least one step", "steps");
        }
        if (steps.size() > MAX_STEPS) {
            problems.add(DetailCode.LIMIT_EXCEEDED, "At most " + MAX_STEPS + " steps are allowed", "steps");
        }
    }

    private static void checkSteps(
            List<StepDefinitionDraft> steps, Set<String> allStepIds, ValidationProblems problems) {
        Set<String> seenStepIds = new HashSet<>();
        for (int i = 0; i < steps.size(); i++) {
            StepDefinitionDraft step = steps.get(i);
            String path = "steps[" + i + "]";
            checkStepId(step.stepId(), path + ".stepId", seenStepIds, problems);
            if (step.priority() == null) {
                problems.add(DetailCode.PRIORITY_REQUIRED, "priority is required", path + ".priority");
            }
            if (step.maxAttempts() == null || step.maxAttempts() < 1) {
                problems.add(DetailCode.INVALID_MAX_ATTEMPTS, "maxAttempts must be at least 1", path + ".maxAttempts");
            }
            checkDependencies(step, path + ".dependencies", allStepIds, problems);
        }
    }

    private static void checkStepId(String stepId, String field, Set<String> seenStepIds, ValidationProblems problems) {
        if (isMissing(stepId)) {
            problems.add(DetailCode.STEP_ID_REQUIRED, "stepId is required", field);
            return;
        }
        checkIdentifier(stepId, field, problems);
        if (!seenStepIds.add(stepId)) {
            problems.add(DetailCode.DUPLICATE_STEP_ID, "Another step already uses this stepId", field);
        }
    }

    /** Rules shared by workflowName and stepId, both of which appear in URLs (D-037). */
    private static void checkIdentifier(String value, String field, ValidationProblems problems) {
        if (!hasAllowedCharacters(value)) {
            problems.add(DetailCode.INVALID_CHARACTER,
                    "Only letters, digits, '.', '-', '_' and inner spaces are allowed, and not exactly '.' or '..'",
                    field);
        }
        if (value.length() > MAX_ID_LENGTH) {
            problems.add(DetailCode.LIMIT_EXCEEDED, "At most " + MAX_ID_LENGTH + " characters are allowed", field);
        }
    }

    private static void checkDependencies(
            StepDefinitionDraft step, String field, Set<String> allStepIds, ValidationProblems problems) {
        List<String> dependencies = dependenciesOf(step);
        // Counted before the loop, because the limit is reported before the entries (D-046).
        if (new HashSet<>(dependencies).size() > MAX_DEPENDENCIES_PER_STEP) {
            problems.add(DetailCode.LIMIT_EXCEEDED,
                    "At most " + MAX_DEPENDENCIES_PER_STEP + " distinct dependencies are allowed", field);
        }
        Set<String> seenDependencies = new HashSet<>();
        for (int i = 0; i < dependencies.size(); i++) {
            String dependency = dependencies.get(i);
            if (!seenDependencies.add(dependency)) {
                continue;
            }
            // Missing ids are never in allStepIds, so a null or blank entry is unknown too.
            if (!allStepIds.contains(dependency)) {
                problems.add(DetailCode.UNKNOWN_DEPENDENCY, "No step has this stepId", field + "[" + i + "]");
            } else if (dependency.equals(step.stepId())) {
                problems.add(DetailCode.SELF_DEPENDENCY, "A step cannot depend on itself", field + "[" + i + "]");
            }
        }
    }

    /** Skipped when a stepId is duplicated, because the graph is then ambiguous (D-031). */
    private void checkCycles(
            List<StepDefinitionDraft> steps, Set<String> allStepIds, ValidationProblems problems) {
        Map<String, Set<String>> dependenciesByStepId = new LinkedHashMap<>();
        for (StepDefinitionDraft step : steps) {
            if (isMissing(step.stepId())) {
                continue;
            }
            Set<String> knownDependencies = new HashSet<>(dependenciesOf(step));
            knownDependencies.removeIf(id -> !allStepIds.contains(id) || id.equals(step.stepId()));
            if (dependenciesByStepId.put(step.stepId(), knownDependencies) != null) {
                return;
            }
        }
        List<String> remaining = cycleDetector.findStepsInOrBehindCycle(dependenciesByStepId);
        if (!remaining.isEmpty()) {
            // The one message that repeats client values; each id appears once (D-046).
            problems.add(DetailCode.DEPENDENCY_CYCLE,
                    "These steps are in or behind a dependency cycle: " + String.join(", ", remaining), null);
        }
    }

    /** Includes ids that break the character or length rule, so one mistake gives one problem (D-046). */
    private static Set<String> presentStepIds(List<StepDefinitionDraft> steps) {
        Set<String> stepIds = new HashSet<>();
        for (StepDefinitionDraft step : steps) {
            if (!isMissing(step.stepId())) {
                stepIds.add(step.stepId());
            }
        }
        return stepIds;
    }

    private static boolean hasAllowedCharacters(String value) {
        return ALLOWED_CHARACTERS.matcher(value).matches()
                && !value.startsWith(" ")
                && !value.endsWith(" ")
                && !value.equals(".")
                && !value.equals("..");
    }

    private static boolean isMissing(String value) {
        return value == null || value.isBlank();
    }

    /** Only called on a step without problems. */
    private StepDefinition toDefinition(StepDefinitionDraft step) {
        Set<String> dependencies = new LinkedHashSet<>(dependenciesOf(step));
        return new StepDefinition(step.stepId(), step.priority(), step.maxAttempts(), dependencies);
    }

    private static List<String> dependenciesOf(StepDefinitionDraft step) {
        return step.dependencies() == null ? List.of() : step.dependencies();
    }
}
