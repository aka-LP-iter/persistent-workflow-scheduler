package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.StepStatus;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

// No Spring: every repetition gets its own service and storage.
class ConcurrentClaimTest {

    private static final int THREADS = 50;
    private static final int STEPS = 200;
    private static final int MAX_COUNT = 3;
    private static final int ROUNDS = 20;
    private static final String WORKFLOW = "wf";

    private RunService runService;
    private String runId;

    @BeforeEach
    void startRun() {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        List<StepDefinitionDraft> steps = IntStream.range(0, STEPS)
                .mapToObj(i -> new StepDefinitionDraft("s" + i, i % 7, 1, List.of()))
                .toList();
        workflowService.register(new WorkflowDefinitionDraft(WORKFLOW, steps));
        runService = new RunService(workflowService, new InMemoryRunRepository(), new RunIdGenerator(), new SimpleMeterRegistry());
        runId = runService.startRun(WORKFLOW, "r1").runId();
    }

    @RepeatedTest(ROUNDS)
    @DisplayName("T-49 50 threads claiming on one run never get the same step twice, and claim every step")
    void concurrentClaimsNeverOverlap() throws Exception {
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<String> claimedStepIds = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
            List<Future<List<String>>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                String workerId = "w" + i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return claimUntilEmpty(workerId);
                }));
            }
            boolean allReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown(); // before the assertion, so closing the executor never hangs
            assertThat(allReady).isTrue();

            for (Future<List<String>> future : futures) {
                claimedStepIds.addAll(future.get(10, TimeUnit.SECONDS));
            }
        }

        assertThat(claimedStepIds).doesNotHaveDuplicates().hasSize(STEPS);
        assertThat(runService.getSummary(runId).steps())
                .allSatisfy(step -> {
                    assertThat(step.status()).isEqualTo(StepStatus.IN_PROGRESS);
                    assertThat(step.attemptCount()).isEqualTo(1);
                });
    }

    private List<String> claimUntilEmpty(String workerId) {
        List<String> stepIds = new ArrayList<>();
        List<ClaimedStep> claimed;
        do {
            claimed = runService.claim(runId, workerId, MAX_COUNT);
            claimed.forEach(step -> stepIds.add(step.stepId()));
        } while (!claimed.isEmpty());
        return stepIds;
    }
}
