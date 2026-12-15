package com.kjhaveri.scheduler.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static com.kjhaveri.scheduler.domain.TestWorkflows.step;
import static com.kjhaveri.scheduler.domain.TestWorkflows.workflow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class RunClaimTest {

    private static final String WORKER = "worker-a";

    @Test
    @DisplayName("T-40 the first claim on a new run returns only the steps with no dependencies")
    void firstClaimReturnsRoots() {
        Run run = newRun(workflow(step("a", 1), step("b", 1, "a"), step("c", 1), step("d", 9, "a", "c")));

        assertThat(stepIds(run.claim(WORKER, 10))).containsExactly("a", "c");
    }

    @Test
    @DisplayName("T-41 mixed and equal priorities are claimed priority desc, then stepId asc")
    void claimOrder() {
        Run run = newRun(workflow(step("low", -1), step("b", 5), step("a", 5), step("high", 10), step("mid", 0)));

        assertThat(stepIds(run.claim(WORKER, 10))).containsExactly("high", "a", "b", "mid", "low");
    }

    @Test
    @DisplayName("T-42 maxCount smaller than the runnable steps truncates, in claim order")
    void maxCountTruncates() {
        Run run = newRun(workflow(step("a", 1), step("b", 2), step("c", 3)));

        assertThat(stepIds(run.claim(WORKER, 2))).containsExactly("c", "b");
        assertThat(stepIds(run.claim(WORKER, 2))).containsExactly("a");
    }

    @ParameterizedTest(name = "T-42 maxCount {0}, larger than the runnable steps, returns fewer")
    @ValueSource(ints = {4, 500})
    void maxCountLargerReturnsFewer(int maxCount) {
        Run run = newRun(workflow(step("a", 1), step("b", 1), step("c", 1)));

        assertThat(stepIds(run.claim(WORKER, maxCount))).containsExactly("a", "b", "c");
    }

    @Test
    @DisplayName("T-42 nothing runnable while steps are in progress returns []")
    void nothingRunnableReturnsEmpty() {
        Run run = newRun(workflow(step("a", 1), step("b", 1, "a")));
        run.claim(WORKER, 1);

        assertThat(run.claim(WORKER, 5)).isEmpty();
    }

    @Test
    @DisplayName("T-43 a claimed step is in_progress with attemptCount 1 and lastWorkerId set, and attemptNumber 1")
    void claimedStepState() {
        Run run = newRun(workflow(step("a", 1), step("b", 1)));

        List<ClaimedStep> claimed = run.claim(WORKER, 1);

        assertThat(claimed).containsExactly(new ClaimedStep("a", 1));
        assertThat(run.summary().steps()).containsExactly(
                new RunSummary.Step("a", StepStatus.IN_PROGRESS, 1, WORKER),
                new RunSummary.Step("b", StepStatus.PENDING, 0, null));
    }

    @Test
    @DisplayName("T-44 a second claim does not return steps that are in_progress")
    void inProgressStepsAreNotClaimedAgain() {
        Run run = newRun(workflow(step("a", 3), step("b", 2), step("c", 1)));
        run.claim("w1", 2);

        assertThat(run.claim("w2", 10)).containsExactly(new ClaimedStep("c", 1));
        assertThat(run.summary().steps()).extracting(RunSummary.Step::lastWorkerId).containsExactly("w1", "w1", "w2");
    }

    @Test
    @DisplayName("T-45 a step whose dependency has not succeeded is not returned, even after the dependency is claimed")
    void stepWithUnfinishedDependencyIsNotReturned() {
        Run run = newRun(workflow(step("a", 1), step("child", 100, "a")));

        assertThat(stepIds(run.claim(WORKER, 5))).containsExactly("a");
        assertThat(run.claim(WORKER, 5)).isEmpty();
    }

    @Test
    @DisplayName("T-50 stepIds a10, a2, B at equal priority are claimed B, a10, a2")
    void lexicographicClaimOrder() {
        Run run = newRun(workflow(step("a2", 0), step("a10", 0), step("B", 0)));

        assertThat(stepIds(run.claim(WORKER, 3))).containsExactly("B", "a10", "a2");
    }

    @Test
    @DisplayName("T-52 a new run's ready set is exactly the steps with no dependencies")
    void readySetOfNewRun() {
        WorkflowDefinition definition =
                workflow(step("a", 1), step("b", 7, "a"), step("c", 2), step("d", 1, "b", "c"));
        Run run = newRun(definition);

        assertThat(run.readyStepIds()).containsExactly("c", "a");
        assertThat(run.unmetDependencies("a")).isZero();
        assertThat(run.unmetDependencies("b")).isEqualTo(1);
        assertThat(run.unmetDependencies("d")).isEqualTo(2);
        assertThat(run.hasRunnableSteps()).isTrue();
        ReadinessOracle.assertInvariants(run, definition);
    }

    @Test
    @DisplayName("T-52 a dependency listed twice counts once: unmetDependencies 1")
    void repeatedDependencyCountsOnce() {
        Run run = newRun(workflow(step("a", 1), step("b", 1, "a", "a")));

        assertThat(run.unmetDependencies("b")).isEqualTo(1);
    }

    @Test
    @DisplayName("T-53 claims of 1 until nothing is runnable keep the ready set equal to a full scan")
    void claimsUntilNothingRunnable() {
        WorkflowDefinition definition = workflow(
                step("a", 1), step("b", 5), step("c", 5), step("d", 0, "a"), step("e", 3), step("f", 2, "e", "b"));
        Run run = newRun(definition);
        ReadinessOracle.assertInvariants(run, definition);

        int claims = 0;
        while (run.hasRunnableSteps()) {
            List<String> before = run.readyStepIds();
            List<ClaimedStep> claimed = run.claim(WORKER, 1);

            assertThat(claimed).hasSize(1);
            assertThat(claimed.getFirst().stepId()).isEqualTo(before.getFirst());
            assertThat(run.readyStepIds()).isEqualTo(before.subList(1, before.size()));
            ReadinessOracle.assertInvariants(run, definition);
            claims++;
        }

        assertThat(claims).isEqualTo(4);
        assertThat(run.hasRunnableSteps()).isFalse();
        assertThat(run.claim(WORKER, 1)).isEmpty();
    }

    @Test
    @DisplayName("D-060 a claim that returns steps adds 1 to the version, once per call")
    void claimBumpsVersionOnce() {
        Run run = newRun(workflow(step("a", 1), step("b", 1), step("c", 1)));
        assertThat(run.version()).isZero();

        run.claim(WORKER, 2);
        assertThat(run.version()).isEqualTo(1);

        run.claim(WORKER, 2);
        assertThat(run.version()).isEqualTo(2);
    }

    @Test
    @DisplayName("D-060 a claim that returns [] leaves the version unchanged")
    void emptyClaimKeepsVersion() {
        Run run = newRun(workflow(step("a", 1)));
        run.claim(WORKER, 1);

        run.claim(WORKER, 1);

        assertThat(run.version()).isEqualTo(1);
    }

    @ParameterizedTest(name = "T-47 workerId [{0}] is WORKER_ID_REQUIRED and changes nothing")
    @ValueSource(strings = {"", "  "})
    void blankWorkerIdChangesNothing(String workerId) {
        assertRejectedWithoutChange(workerId, 1, ErrorCode.WORKER_ID_REQUIRED);
    }

    @Test
    @DisplayName("T-47 a null workerId is WORKER_ID_REQUIRED and changes nothing")
    void nullWorkerIdChangesNothing() {
        assertRejectedWithoutChange(null, 1, ErrorCode.WORKER_ID_REQUIRED);
    }

    @Test
    @DisplayName("T-47 a workerId of 129 characters is ID_TOO_LONG and changes nothing")
    void tooLongWorkerIdChangesNothing() {
        assertRejectedWithoutChange("w".repeat(129), 1, ErrorCode.ID_TOO_LONG);
    }

    @ParameterizedTest(name = "T-46 maxCount {0} is INVALID_MAX_COUNT and changes nothing")
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void invalidMaxCountChangesNothing(int maxCount) {
        assertRejectedWithoutChange(WORKER, maxCount, ErrorCode.INVALID_MAX_COUNT);
    }

    @Test
    @DisplayName("D-059 a blank workerId with maxCount 0 is WORKER_ID_REQUIRED")
    void workerIdCheckedBeforeMaxCount() {
        assertRejectedWithoutChange(" ", 0, ErrorCode.WORKER_ID_REQUIRED);
    }

    @Test
    @DisplayName("T-46 checkMaxCount rejects a missing maxCount and accepts 1")
    void checkMaxCount() {
        DomainException exception = catchThrowableOfType(DomainException.class, () -> Run.checkMaxCount(null));
        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(ErrorCode.INVALID_MAX_COUNT);

        Run.checkMaxCount(1);
    }

    @Test
    @DisplayName("the list a claim returns is unmodifiable")
    void claimedListIsUnmodifiable() {
        assertThat(newRun(workflow(step("a", 1))).claim(WORKER, 1)).isUnmodifiable();
    }

    private static void assertRejectedWithoutChange(String workerId, int maxCount, ErrorCode expectedCode) {
        Run run = newRun(workflow(step("a", 1), step("b", 1), step("c", 1, "a")));
        run.claim(WORKER, 1);
        RunSummary summaryBefore = run.summary();
        List<String> readyBefore = run.readyStepIds();
        long versionBefore = run.version();

        DomainException exception =
                catchThrowableOfType(DomainException.class, () -> run.claim(workerId, maxCount));

        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(expectedCode);
        assertThat(run.summary()).isEqualTo(summaryBefore);
        assertThat(run.readyStepIds()).isEqualTo(readyBefore);
        assertThat(run.version()).isEqualTo(versionBefore);
    }

    private static Run newRun(WorkflowDefinition definition) {
        return new Run("run-1", "req-1", definition);
    }

    private static List<String> stepIds(List<ClaimedStep> claimed) {
        return claimed.stream().map(ClaimedStep::stepId).toList();
    }
}
