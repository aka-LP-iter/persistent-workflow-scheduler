package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.StepStatus;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

// No Spring: the service is built by hand around a repository that counts saves.
class RunServiceClaimTest {

    private static final String WORKFLOW = "wf";

    private final RecordingRunRepository repository = new RecordingRunRepository();
    private RunService runService;
    private String runId;

    @BeforeEach
    void startRun() {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(new WorkflowDefinitionDraft(WORKFLOW, List.of(
                new StepDefinitionDraft("a", 1, 1, List.of()),
                new StepDefinitionDraft("b", 5, 1, List.of()),
                new StepDefinitionDraft("c", 1, 1, List.of("a")))));
        runService = new RunService(workflowService, repository, new RunIdGenerator());
        runId = runService.startRun(WORKFLOW, "r1").runId();
    }

    @Test
    @DisplayName("T-48 an unknown run is RUN_NOT_FOUND, and no lock or entry is created for it")
    void unknownRun() {
        assertRejected(() -> runService.claim("run-404", "w1", 1), ErrorCode.RUN_NOT_FOUND);

        assertThat(repository.findLock("run-404")).isEmpty();
        assertThat(repository.findById("run-404")).isEmpty();
    }

    @Test
    @DisplayName("T-48 D-059 an unknown run with a blank workerId and maxCount 0 is still RUN_NOT_FOUND")
    void runCheckedFirst() {
        assertRejected(() -> runService.claim("run-404", " ", 0), ErrorCode.RUN_NOT_FOUND);
    }

    @Test
    @DisplayName("T-47 D-059 a known run with a blank workerId and maxCount 0 is WORKER_ID_REQUIRED")
    void workerIdCheckedBeforeMaxCount() {
        assertRejected(() -> runService.claim(runId, " ", 0), ErrorCode.WORKER_ID_REQUIRED);
    }

    @Test
    @DisplayName("T-47 D-059 a workerId of 129 characters with maxCount 0 is ID_TOO_LONG")
    void workerIdLengthCheckedBeforeMaxCount() {
        assertRejected(() -> runService.claim(runId, "w".repeat(129), 0), ErrorCode.ID_TOO_LONG);
    }

    @Test
    @DisplayName("T-46 a missing maxCount is INVALID_MAX_COUNT")
    void missingMaxCount() {
        assertRejected(() -> runService.claim(runId, "w1", null), ErrorCode.INVALID_MAX_COUNT);
    }

    @Test
    @DisplayName("D-051 a claim saves the run exactly once, also when it returns []")
    void claimSavesOnce() {
        runService.claim(runId, "w1", 5);
        assertThat(repository.saves).isEqualTo(1);

        assertThat(runService.claim(runId, "w1", 5)).isEmpty();
        assertThat(repository.saves).isEqualTo(2);
    }

    @Test
    @DisplayName("D-051 a rejected claim saves nothing")
    void rejectedClaimSavesNothing() {
        catchThrowableOfType(DomainException.class, () -> runService.claim(runId, "", 1));
        catchThrowableOfType(DomainException.class, () -> runService.claim(runId, "w1", 0));
        catchThrowableOfType(DomainException.class, () -> runService.claim("run-404", "w1", 1));

        assertThat(repository.saves).isZero();
    }

    @Test
    @DisplayName("a claim returns the steps in claim order, and the summary shows them in_progress")
    void claimThenSummary() {
        List<ClaimedStep> claimed = runService.claim(runId, "w1", 5);

        assertThat(claimed).containsExactly(new ClaimedStep("b", 1), new ClaimedStep("a", 1));
        assertThat(runService.getSummary(runId).steps()).containsExactly(
                new RunSummary.Step("a", StepStatus.IN_PROGRESS, 1, "w1"),
                new RunSummary.Step("b", StepStatus.IN_PROGRESS, 1, "w1"),
                new RunSummary.Step("c", StepStatus.PENDING, 0, null));
    }

    private static void assertRejected(Executable claim, ErrorCode expectedCode) {
        DomainException exception = catchThrowableOfType(DomainException.class, claim::execute);
        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(expectedCode);
    }

    /** Counts saves, and otherwise behaves like the real repository. */
    private static final class RecordingRunRepository implements RunRepository {

        private final InMemoryRunRepository delegate = new InMemoryRunRepository();
        private int saves;

        @Override
        public CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun) {
            return delegate.createIfAbsent(workflowName, requestId, newRun);
        }

        @Override
        public Optional<Run> findById(String runId) {
            return delegate.findById(runId);
        }

        @Override
        public Optional<Lock> findLock(String runId) {
            return delegate.findLock(runId);
        }

        @Override
        public void save(Run run) {
            saves++;
            delegate.save(run);
        }
    }
}
