package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

// No Spring: the Run platform's skip-a-busy-run operations used by claims from any run (D-063).
class RunServiceTryClaimTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final RecordingRunRepository repository = new RecordingRunRepository();
    private RunService runService;

    @BeforeEach
    void setUp() {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(new WorkflowDefinitionDraft("wf", List.of(
                new StepDefinitionDraft("a", 1, 1, List.of()),
                new StepDefinitionDraft("b", 5, 1, List.of()),
                new StepDefinitionDraft("c", 1, 1, List.of("a")))));
        workflowService.register(new WorkflowDefinitionDraft("single", List.of(
                new StepDefinitionDraft("a", 1, 1, List.of()))));
        runService = new RunService(workflowService, repository, new RunIdGenerator(), new SimpleMeterRegistry());
    }

    @Test
    @DisplayName("T-95 (supporting) runsWithRunnableSteps() on an empty store is []")
    void emptyStore() {
        assertThat(runService.runsWithRunnableSteps()).isEmpty();
    }

    @Test
    @DisplayName("T-95 (supporting) runsWithRunnableSteps() leaves out a drained run and a finished run")
    void onlyRunsWithRunnableSteps() {
        String ready = start("wf", "r1");
        String drained = start("single", "r2");
        runService.claim(drained, "w1", 1);
        String finished = start("single", "r3");
        runService.claim(finished, "w1", 1);
        runService.complete(finished, "a", "w1", 1, "success");

        assertThat(runService.runsWithRunnableSteps()).containsExactly(ready);
    }

    @Test
    @DisplayName("T-94 (Run part) runsWithRunnableSteps() leaves out a run whose lock another thread holds, without waiting")
    void listingSkipsBusyRun() throws Exception {
        String busy = start("wf", "r1");
        String free = start("wf", "r2");

        try (RunLockHolder ignored = new RunLockHolder(repository.findLock(busy).orElseThrow())) {
            List<String> listed = assertTimeoutPreemptively(TIMEOUT, () -> runService.runsWithRunnableSteps());
            assertThat(listed).containsExactly(free);
        }
        assertThat(runService.runsWithRunnableSteps()).containsExactlyInAnyOrder(busy, free);
    }

    @Test
    @DisplayName("T-94 (Run part) tryClaim on a run whose lock another thread holds returns [] without waiting, and changes nothing")
    void tryClaimSkipsBusyRun() throws Exception {
        String runId = start("wf", "r1");
        RunSummary before = runService.getSummary(runId);

        try (RunLockHolder ignored = new RunLockHolder(repository.findLock(runId).orElseThrow())) {
            List<ClaimedStep> claimed = assertTimeoutPreemptively(TIMEOUT, () -> runService.tryClaim(runId, "w1", 1));
            assertThat(claimed).isEmpty();
        }
        assertThat(runService.getSummary(runId)).isEqualTo(before);
        assertThat(version(runId)).isZero();
        assertThat(repository.saves).isZero();
    }

    @Test
    @DisplayName("NFR-14 D-061 tryClaim(runId, w, 1) claims the first step in claim order, saves once and logs one line")
    void tryClaimClaimsFirstStep() {
        String runId = start("wf", "r1");
        LogCapture logs = LogCapture.attach();
        try {
            assertThat(runService.tryClaim(runId, "w1", 1)).containsExactly(new ClaimedStep("b", 1));
        } finally {
            logs.detach();
        }

        assertThat(repository.saves).isEqualTo(1);
        assertThat(version(runId)).isEqualTo(1);
        assertThat(logs.lines()).containsExactly(
                "event=step_transition runId=run-1 stepId=b workerId=w1 attemptNumber=1 from=pending to=in_progress");
    }

    @Test
    @DisplayName("D-060 tryClaim on a drained run returns [] and leaves the version unchanged")
    void tryClaimOnDrainedRun() {
        String runId = start("single", "r1");
        runService.claim(runId, "w1", 1);
        long version = version(runId);

        assertThat(runService.tryClaim(runId, "w1", 1)).isEmpty();
        assertThat(version(runId)).isEqualTo(version);
    }

    @Test
    @DisplayName("tryClaim on an unknown run returns [] and creates no lock or entry")
    void tryClaimOnUnknownRun() {
        assertThat(runService.tryClaim("run-404", "w1", 1)).isEmpty();

        assertThat(repository.exists("run-404")).isFalse();
        assertThat(repository.saves).isZero();
    }

    private String start(String workflowName, String requestId) {
        return runService.startRun(workflowName, requestId).runId();
    }

    private long version(String runId) {
        return repository.read(runId, RunRepository.LockMode.WAIT, Run::version).orElseThrow();
    }
}
