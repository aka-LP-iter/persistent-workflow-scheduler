package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.DomainException;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

// No Spring: every repetition gets its own service and storage.
class ConcurrentCompleteTest {

    private static final int WORKERS = 8;
    private static final int WIDTH = 20;
    private static final int MAX_COUNT = 2;
    private static final int MAX_ATTEMPTS = 3;
    private static final int ROUNDS = 20;
    private static final long TIMEOUT_SECONDS = 20;
    private static final String WORKFLOW = "wf";

    private final Map<String, List<String>> dependenciesByStepId = new ConcurrentHashMap<>();
    private RunService runService;
    private String runId;

    /** 20 roots, 20 middle steps each on two roots, 20 leaves each on two middle steps. */
    @BeforeEach
    void startRun() {
        List<StepDefinitionDraft> steps = new ArrayList<>();
        for (int i = 0; i < WIDTH; i++) {
            steps.add(step("r" + i, List.of()));
        }
        for (int i = 0; i < WIDTH; i++) {
            steps.add(step("m" + i, List.of("r" + i, "r" + (i + 1) % WIDTH)));
        }
        for (int i = 0; i < WIDTH; i++) {
            steps.add(step("l" + i, List.of("m" + i, "m" + (i + 1) % WIDTH)));
        }
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(new WorkflowDefinitionDraft(WORKFLOW, steps));
        runService = new RunService(workflowService, new InMemoryRunRepository(), new RunIdGenerator(), new SimpleMeterRegistry());
        runId = runService.startRun(WORKFLOW, "r1").runId();
    }

    @RepeatedTest(ROUNDS)
    @DisplayName("T-72 8 workers claiming and completing on one run, with retries, keep the invariants and lose no update")
    void concurrentClaimsAndCompletions() throws Exception {
        Map<String, AtomicInteger> claimsByStepId = new ConcurrentHashMap<>();
        Queue<String> rejections = new ConcurrentLinkedQueue<>();
        Queue<String> violations = new ConcurrentLinkedQueue<>();
        AtomicBoolean workersDone = new AtomicBoolean();
        CountDownLatch ready = new CountDownLatch(WORKERS + 1);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(WORKERS + 1)) {
            List<Future<?>> workers = new ArrayList<>();
            for (int i = 0; i < WORKERS; i++) {
                String workerId = "w" + i;
                workers.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    work(workerId, claimsByStepId, rejections);
                    return null;
                }));
            }
            Future<?> observer = executor.submit(() -> {
                ready.countDown();
                start.await();
                while (!workersDone.get()) {
                    violations.addAll(invariantViolations(runService.getSummary(runId)));
                }
                return null;
            });

            boolean allReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown(); // before the assertion, so closing the executor never hangs
            assertThat(allReady).isTrue();
            try {
                for (Future<?> worker : workers) {
                    worker.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                }
            } finally {
                workersDone.set(true);
            }
            observer.get(10, TimeUnit.SECONDS);
        }

        assertThat(rejections).isEmpty();
        assertThat(violations).isEmpty();
        List<RunSummary.Step> steps = runService.getSummary(runId).steps();
        assertThat(steps).hasSize(3 * WIDTH).allSatisfy(step -> {
            assertThat(step.status()).isEqualTo(StepStatus.SUCCEEDED);
            assertThat(step.attemptCount()).as("claims of %s", step.stepId())
                    .isEqualTo(claimsByStepId.get(step.stepId()).get())
                    .isEqualTo(failsFirstAttempt(step.stepId()) ? 2 : 1);
        });
    }

    /** Claims and completes until every step has succeeded. */
    private void work(String workerId, Map<String, AtomicInteger> claimsByStepId, Queue<String> rejections) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            List<ClaimedStep> claimed = runService.claim(runId, workerId, MAX_COUNT);
            if (claimed.isEmpty()) {
                if (allSucceeded()) {
                    return;
                }
                Thread.yield();
                continue;
            }
            for (ClaimedStep step : claimed) {
                claimsByStepId.computeIfAbsent(step.stepId(), id -> new AtomicInteger()).incrementAndGet();
                boolean fail = step.attemptNumber() == 1 && failsFirstAttempt(step.stepId());
                try {
                    runService.complete(runId, step.stepId(), workerId, step.attemptNumber(), fail ? "fail" : "success");
                } catch (DomainException e) {
                    rejections.add(step.stepId() + " attempt " + step.attemptNumber() + ": " + e.code());
                }
            }
        }
        throw new AssertionError("Worker " + workerId + " timed out");
    }

    private boolean allSucceeded() {
        return runService.getSummary(runId).steps().stream().allMatch(step -> step.status() == StepStatus.SUCCEEDED);
    }

    /**
     * I-1 to I-6 from one summary and the definition. Nothing fails its last attempt, so I-5 means no failed or blocked
     * step. I-7 cannot be seen in one summary: the end check that each step's attemptCount equals its claims covers it.
     */
    private List<String> invariantViolations(RunSummary summary) {
        Map<String, RunSummary.Step> steps = summary.steps().stream()
                .collect(Collectors.toMap(RunSummary.Step::stepId, Function.identity()));
        List<String> violations = new ArrayList<>();
        for (RunSummary.Step step : steps.values()) {
            String id = step.stepId();
            StepStatus status = step.status();
            check(violations, step.attemptCount() >= 0 && step.attemptCount() <= MAX_ATTEMPTS, "I-1", id);
            if (status == StepStatus.IN_PROGRESS) {
                check(violations, step.attemptCount() >= 1 && step.lastWorkerId() != null, "I-2", id);
            }
            if (status == StepStatus.PENDING) {
                check(violations, step.attemptCount() < MAX_ATTEMPTS, "I-3", id);
            }
            if (status == StepStatus.IN_PROGRESS || status == StepStatus.SUCCEEDED) {
                boolean dependenciesSucceeded = dependenciesByStepId.get(id).stream()
                        .allMatch(dependency -> steps.get(dependency).status() == StepStatus.SUCCEEDED);
                check(violations, dependenciesSucceeded, "I-4", id);
            }
            check(violations, status != StepStatus.FAILED && status != StepStatus.BLOCKED, "I-5/I-6", id);
        }
        return violations;
    }

    private static void check(List<String> violations, boolean holds, String invariant, String stepId) {
        if (!holds) {
            violations.add(invariant + " " + stepId);
        }
    }

    /** Steps with an even index fail their first attempt, so no step fails its last one. */
    private static boolean failsFirstAttempt(String stepId) {
        return Integer.parseInt(stepId.substring(1)) % 2 == 0;
    }

    private StepDefinitionDraft step(String stepId, List<String> dependencies) {
        dependenciesByStepId.put(stepId, dependencies);
        return new StepDefinitionDraft(stepId, 0, MAX_ATTEMPTS, dependencies);
    }
}
