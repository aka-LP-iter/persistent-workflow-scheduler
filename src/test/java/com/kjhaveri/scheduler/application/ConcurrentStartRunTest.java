package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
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
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

// No Spring: every repetition gets its own service and storage, so ids start at run-1.
class ConcurrentStartRunTest {

    private static final int THREADS = 20;
    private static final int ROUNDS = 50;
    private static final String WORKFLOW = "wf";

    private RunService runService;

    @BeforeEach
    void createService() {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(new WorkflowDefinitionDraft(WORKFLOW,
                List.of(new StepDefinitionDraft("a", 1, 1, List.of()))));
        runService = new RunService(workflowService, new InMemoryRunRepository(), new RunIdGenerator(), new SimpleMeterRegistry());
    }

    @RepeatedTest(ROUNDS)
    @DisplayName("T-35 20 simultaneous starts with one requestId create one run, and all return its id")
    void sameRequestIdCreatesOneRun() throws Exception {
        List<StartedRun> started = startSimultaneously(i -> "same");

        assertThat(started).hasSize(THREADS).allSatisfy(run -> {
            assertThat(run.runId()).isEqualTo("run-1");
            assertThat(run.workflowName()).isEqualTo(WORKFLOW);
            assertThat(run.runStatus()).isEqualTo(RunStatus.RUNNING);
        });
        assertThat(started).filteredOn(StartedRun::created).hasSize(1);
        // The 19 repeats used up no ids.
        assertThat(runService.startRun(WORKFLOW, "next").runId()).isEqualTo("run-2");
    }

    @RepeatedTest(ROUNDS)
    @DisplayName("20 simultaneous starts with different requestIds create run-1 to run-20")
    void differentRequestIdsCreateDifferentRuns() throws Exception {
        List<StartedRun> started = startSimultaneously(i -> "req-" + i);

        assertThat(started).allMatch(StartedRun::created);
        assertThat(started).extracting(StartedRun::runId).containsExactlyInAnyOrderElementsOf(
                IntStream.rangeClosed(1, THREADS).mapToObj(i -> "run-" + i).toList());
    }

    private List<StartedRun> startSimultaneously(IntFunction<String> requestIdOfThread) throws Exception {
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
            List<Future<StartedRun>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                String requestId = requestIdOfThread.apply(i);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return runService.startRun(WORKFLOW, requestId);
                }));
            }
            boolean allReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown(); // before the assertion, so closing the executor never hangs
            assertThat(allReady).isTrue();

            List<StartedRun> started = new ArrayList<>();
            for (Future<StartedRun> future : futures) {
                started.add(future.get(10, TimeUnit.SECONDS));
            }
            return started;
        }
    }
}
