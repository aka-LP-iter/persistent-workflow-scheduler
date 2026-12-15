package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.Lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Reads must take the run lock too, or they could see a half-applied change (D-003, design §4).
class RunServiceLockTest {

    private static final String WORKFLOW = "wf";
    private static final String REQUEST_ID = "r1";

    private final InMemoryRunRepository repository = new InMemoryRunRepository();
    private RunService runService;
    private String runId;

    @BeforeEach
    void startRun() {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(new WorkflowDefinitionDraft(WORKFLOW,
                List.of(new StepDefinitionDraft("a", 1, 1, List.of()))));
        runService = new RunService(workflowService, repository, new RunIdGenerator(), new SimpleMeterRegistry());
        runId = runService.startRun(WORKFLOW, REQUEST_ID).runId();
    }

    @Test
    @DisplayName("the summary waits while another thread holds the run lock")
    void summaryWaitsForRunLock() throws Exception {
        assertWaitsForRunLock(() -> runService.getSummary(runId).runId());
    }

    @Test
    @DisplayName("a repeated start waits while another thread holds the run lock")
    void repeatedStartWaitsForRunLock() throws Exception {
        assertWaitsForRunLock(() -> runService.startRun(WORKFLOW, REQUEST_ID).runId());
    }

    private void assertWaitsForRunLock(Callable<String> readRunId) throws Exception {
        Lock runLock = repository.findLock(runId).orElseThrow();
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<String> result;
            runLock.lock();
            try {
                result = executor.submit(readRunId);
                assertThatThrownBy(() -> result.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                runLock.unlock(); // also when the assertion fails, so closing the executor never hangs
            }
            assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(runId);
        }
    }
}
