package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.StepStatus;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

// No Spring: real threads, each test with its own services and storage. Every wait has a timeout.
class ConcurrentDispatchTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final InMemoryRunRepository repository = new InMemoryRunRepository();
    private WorkflowService workflowService;
    private ListingHookRunService runService;
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(new WorkflowDefinitionDraft("three", List.of(
                new StepDefinitionDraft("a", 3, 1, List.of()),
                new StepDefinitionDraft("b", 2, 1, List.of()),
                new StepDefinitionDraft("c", 1, 1, List.of()))));
        runService = new ListingHookRunService(workflowService, repository);
        dispatchService = new DispatchService(runService);
    }

    @Test
    @DisplayName("T-94 a run busy when the runs are listed is skipped: the claim returns at once with a step from the next run")
    void busyAtListing() throws Exception {
        String a = start("r1");
        String b = start("r2");
        start("r3");
        RunSummary before = runService.getSummary(a);

        try (RunLockHolder ignored = new RunLockHolder(repository.findLock(a).orElseThrow())) {
            List<DispatchedStep> claimed = assertTimeoutPreemptively(TIMEOUT, () -> dispatchService.claim("w1", 1));
            assertThat(claimed).containsExactly(new DispatchedStep(b, "a", 1));
        }
        assertThat(runService.getSummary(a)).isEqualTo(before);
    }

    @Test
    @DisplayName("T-94 a run drained between being listed and being claimed is passed over for the next run")
    void drainedBetweenListedAndClaimed() {
        String a = start("r1");
        String b = start("r2");
        runService.afterListing = () -> runService.claim(a, "w0", 10);

        assertThat(dispatchService.claim("w1", 1)).containsExactly(new DispatchedStep(b, "a", 1));
    }

    @Test
    @DisplayName("T-94 a run busy between being listed and being claimed is skipped without waiting")
    void busyBetweenListedAndClaimed() {
        String a = start("r1");
        String b = start("r2");
        List<RunLockHolder> holders = new ArrayList<>();
        runService.afterListing = () -> {
            try {
                holders.add(new RunLockHolder(repository.findLock(a).orElseThrow()));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };

        try {
            List<DispatchedStep> claimed = assertTimeoutPreemptively(TIMEOUT, () -> dispatchService.claim("w1", 1));
            assertThat(claimed).containsExactly(new DispatchedStep(b, "a", 1));
        } finally {
            holders.forEach(RunLockHolder::close);
        }
        assertThat(runService.getSummary(a).steps()).allSatisfy(step ->
                assertThat(step.status()).isEqualTo(StepStatus.PENDING));
    }

    @RepeatedTest(10)
    @DisplayName("T-98 workers mixing claims from any run and per-run claims never get a step twice, and finish every run")
    void mixedClaimsAreSafe() throws Exception {
        registerMixedWorkflows();
        List<String> runIds = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            for (String workflowName : List.of("chain", "diamond", "independent")) {
                runIds.add(runService.startRun(workflowName, "r" + i).runId());
            }
        }
        int threads = 8;
        Set<String> claimedAttempts = ConcurrentHashMap.newKeySet();
        List<String> duplicates = new ArrayList<>();
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                String workerId = "w" + t;
                Random random = new Random(t);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    while (!allFinished(runIds) && System.nanoTime() < deadline) {
                        for (DispatchedStep step : claimSome(workerId, random, runIds)) {
                            if (!claimedAttempts.add(step.runId() + "/" + step.stepId() + "/" + step.attemptNumber())) {
                                synchronized (duplicates) {
                                    duplicates.add(step.toString());
                                }
                            }
                            runService.complete(step.runId(), step.stepId(), workerId, step.attemptNumber(),
                                    random.nextInt(10) < 7 ? "success" : "fail");
                        }
                    }
                    return null;
                }));
            }
            boolean allReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown(); // before the assertion, so closing the executor never hangs
            assertThat(allReady).isTrue();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(duplicates).isEmpty();
        for (String runId : runIds) {
            RunSummary summary = runService.getSummary(runId);
            assertThat(summary.runStatus()).as(runId).isIn(RunStatus.SUCCEEDED, RunStatus.FAILED);
            assertThat(summary.steps()).as(runId).noneSatisfy(step ->
                    assertThat(step.status()).isIn(StepStatus.PENDING, StepStatus.IN_PROGRESS));
        }
    }

    private List<DispatchedStep> claimSome(String workerId, Random random, List<String> runIds) {
        int maxCount = 1 + random.nextInt(3);
        if (random.nextBoolean()) {
            return dispatchService.claim(workerId, maxCount);
        }
        String runId = runIds.get(random.nextInt(runIds.size()));
        return runService.claim(runId, workerId, maxCount).stream()
                .map(step -> DispatchedStep.of(runId, step))
                .toList();
    }

    private boolean allFinished(List<String> runIds) {
        return runIds.stream().allMatch(runId -> runService.getSummary(runId).runStatus() != RunStatus.RUNNING);
    }

    private void registerMixedWorkflows() {
        workflowService.register(new WorkflowDefinitionDraft("chain", List.of(
                new StepDefinitionDraft("a", 1, 2, List.of()),
                new StepDefinitionDraft("b", 1, 2, List.of("a")),
                new StepDefinitionDraft("c", 1, 1, List.of("b")))));
        workflowService.register(new WorkflowDefinitionDraft("diamond", List.of(
                new StepDefinitionDraft("a", 1, 3, List.of()),
                new StepDefinitionDraft("b", 2, 1, List.of("a")),
                new StepDefinitionDraft("c", 1, 2, List.of("a")),
                new StepDefinitionDraft("d", 1, 1, List.of("b", "c")))));
        workflowService.register(new WorkflowDefinitionDraft("independent", List.of(
                new StepDefinitionDraft("a", 1, 3, List.of()),
                new StepDefinitionDraft("b", 2, 1, List.of()),
                new StepDefinitionDraft("c", 3, 2, List.of()),
                new StepDefinitionDraft("d", 4, 1, List.of()),
                new StepDefinitionDraft("e", 5, 3, List.of()))));
    }

    private String start(String requestId) {
        return runService.startRun("three", requestId).runId();
    }

    /** Runs a test's hook after listing the runs, to change a run between being listed and being claimed. */
    private static final class ListingHookRunService extends RunService {

        Runnable afterListing = () -> { };

        ListingHookRunService(WorkflowService workflowService, RunRepository repository) {
            super(workflowService, repository, new RunIdGenerator(), new SimpleMeterRegistry());
        }

        @Override
        public List<String> runsWithRunnableSteps() {
            List<String> runIds = super.runsWithRunnableSteps();
            afterListing.run();
            return runIds;
        }
    }
}
