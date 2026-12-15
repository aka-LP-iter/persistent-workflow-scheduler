package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.CompletionOutcome;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.StepStatus;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

// No Spring: the service is built by hand around a repository that counts saves.
class RunServiceCompleteTest {

    private static final String WORKFLOW = "wf";

    private final RecordingRunRepository repository = new RecordingRunRepository();
    private RunService runService;
    private String runId;

    @BeforeEach
    void startRunAndClaim() {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(new WorkflowDefinitionDraft(WORKFLOW, List.of(
                new StepDefinitionDraft("a", 1, 2, List.of()),
                new StepDefinitionDraft("b", 1, 1, List.of("a")))));
        runService = new RunService(workflowService, repository, new RunIdGenerator(), new SimpleMeterRegistry());
        runId = runService.startRun(WORKFLOW, "r1").runId();
        runService.claim(runId, "w1", 1);
        repository.saves = 0;
    }

    @Test
    @DisplayName("T-70 an unknown run is RUN_NOT_FOUND, and no lock or entry is created for it")
    void unknownRun() {
        assertRejected(() -> runService.complete("run-404", "a", "w1", 1, "success"), ErrorCode.RUN_NOT_FOUND);

        assertThat(repository.findLock("run-404")).isEmpty();
        assertThat(repository.findById("run-404")).isEmpty();
    }

    @Test
    @DisplayName("T-70 an unknown run with a blank workerId, attemptNumber 0 and result done is still RUN_NOT_FOUND")
    void runCheckedFirst() {
        assertRejected(() -> runService.complete("run-404", "a", " ", 0, "done"), ErrorCode.RUN_NOT_FOUND);
    }

    @Test
    @DisplayName("D-017 a blank workerId with attemptNumber 0 is WORKER_ID_REQUIRED")
    void workerIdCheckedFirst() {
        assertRejected(() -> runService.complete(runId, "a", " ", 0, "done"), ErrorCode.WORKER_ID_REQUIRED);
    }

    @Test
    @DisplayName("D-017 a workerId of 129 characters with attemptNumber 0 is ID_TOO_LONG")
    void workerIdLengthCheckedBeforeAttemptNumber() {
        assertRejected(() -> runService.complete(runId, "a", "w".repeat(129), 0, "done"), ErrorCode.ID_TOO_LONG);
    }

    @Test
    @DisplayName("D-017 attemptNumber 0 with result done is INVALID_ATTEMPT_NUMBER")
    void attemptNumberCheckedBeforeResult() {
        assertRejected(() -> runService.complete(runId, "a", "w1", 0, "done"), ErrorCode.INVALID_ATTEMPT_NUMBER);
    }

    @Test
    @DisplayName("T-68 a missing attemptNumber is INVALID_ATTEMPT_NUMBER")
    void missingAttemptNumber() {
        assertRejected(() -> runService.complete(runId, "a", "w1", null, "success"), ErrorCode.INVALID_ATTEMPT_NUMBER);
    }

    @Test
    @DisplayName("T-70 bad input on an unknown step is the input error, not STEP_NOT_FOUND")
    void inputCheckedBeforeStep() {
        assertRejected(() -> runService.complete(runId, "zzz", "w1", 1, "done"), ErrorCode.INVALID_RESULT);
        assertRejected(() -> runService.complete(runId, "zzz", "w1", 1, "success"), ErrorCode.STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("D-051 an accepted completion saves the run exactly once")
    void completionSavesOnce() {
        runService.complete(runId, "a", "w1", 1, "fail");

        assertThat(repository.saves).isEqualTo(1);
    }

    @Test
    @DisplayName("D-051 a rejected completion saves nothing, whether an input check or a domain check rejects it")
    void rejectedCompletionSavesNothing() {
        assertRejected(() -> runService.complete(runId, "a", "", 1, "success"), ErrorCode.WORKER_ID_REQUIRED);
        assertRejected(() -> runService.complete(runId, "a", "w1", 1, "done"), ErrorCode.INVALID_RESULT);
        assertRejected(() -> runService.complete("run-404", "a", "w1", 1, "success"), ErrorCode.RUN_NOT_FOUND);
        assertRejected(() -> runService.complete(runId, "a", "w2", 1, "success"), ErrorCode.WORKER_MISMATCH);
        assertRejected(() -> runService.complete(runId, "b", "w1", 1, "success"), ErrorCode.STEP_NOT_IN_PROGRESS);

        assertThat(repository.saves).isZero();
    }

    @Test
    @DisplayName("the outcome matches the summary afterwards")
    void outcomeMatchesSummary() {
        CompletionOutcome outcome = runService.complete(runId, "a", "w1", 1, "success");

        RunSummary summary = runService.getSummary(runId);
        assertThat(outcome).isEqualTo(new CompletionOutcome("a", StepStatus.SUCCEEDED, 1, RunStatus.RUNNING, List.of()));
        assertThat(summary.runStatus()).isEqualTo(outcome.runStatus());
        assertThat(summary.steps()).contains(new RunSummary.Step("a", outcome.stepStatus(), outcome.attemptCount(), "w1"));
        assertThat(runService.claim(runId, "w2", 5)).extracting("stepId").containsExactly("b");
    }

    private static void assertRejected(Executable complete, ErrorCode expectedCode) {
        DomainException exception = catchThrowableOfType(DomainException.class, complete::execute);
        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(expectedCode);
    }
}
