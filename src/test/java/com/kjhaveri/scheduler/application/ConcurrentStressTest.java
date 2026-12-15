package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.CompletionOutcome;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.ReadinessOracle;
import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-103: many worker threads claim (within one run and from any run) and complete at random until every run has
 * finished. Checks safety only: no attempt claimed or completed twice, every run finished, invariants hold. Turn
 * order is not checked under concurrency (D-065). No Spring: the services are built by hand.
 */
class ConcurrentStressTest {

    private static final int WORKERS = 8;
    private static final int RUNS_PER_WORKFLOW = 10;
    private static final long DEADLINE_MILLIS = 30_000;
    private static final List<ErrorCode> STALE_COMPLETION_CODES =
            List.of(ErrorCode.STEP_NOT_IN_PROGRESS, ErrorCode.WORKER_MISMATCH, ErrorCode.ATTEMPT_MISMATCH);

    private final InMemoryRunRepository repository = new InMemoryRunRepository();
    private final WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
    private final RunService runService = new RunService(workflowService, repository, new RunIdGenerator(), new SimpleMeterRegistry());
    private final DispatchService dispatchService = new DispatchService(runService);

    /** One claimed attempt: what a worker may complete once. */
    private record Attempt(String runId, String stepId, int attemptNumber) {
    }

    @Test
    @DisplayName("T-103 8 threads claim and complete at random over 30 runs: each attempt claimed and completed once, all runs finish, invariants hold")
    void stress() throws Exception {
        registerWorkflows();
        List<String> runIds = new ArrayList<>();
        for (String workflowName : List.of("chain", "diamond", "fan-out")) {
            for (int i = 0; i < RUNS_PER_WORKFLOW; i++) {
                runIds.add(runService.startRun(workflowName, "req-" + i).runId());
            }
        }

        Set<Attempt> claimed = ConcurrentHashMap.newKeySet();
        Set<Attempt> completed = ConcurrentHashMap.newKeySet();
        Queue<String> problems = new ConcurrentLinkedQueue<>();
        CountDownLatch start = new CountDownLatch(1);
        long deadline = System.currentTimeMillis() + DEADLINE_MILLIS;

        List<Thread> threads = new ArrayList<>();
        for (int w = 0; w < WORKERS; w++) {
            String workerId = "worker-" + w;
            Random random = new Random(w);
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                    work(workerId, random, runIds, claimed, completed, problems, deadline);
                } catch (Throwable e) {
                    problems.add(workerId + ": " + e);
                }
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join(DEADLINE_MILLIS + 5_000);
            assertThat(thread.isAlive()).as("worker thread still running").isFalse();
        }

        assertThat(problems).isEmpty();
        // Every run claims at least its first step, so a test that did no work cannot pass.
        assertThat(claimed).hasSizeGreaterThanOrEqualTo(runIds.size());
        assertThat(completed).as("every claimed attempt completed once").isEqualTo(claimed);
        for (String runId : runIds) {
            assertThat(runService.getSummary(runId).runStatus()).as(runId).isNotEqualTo(RunStatus.RUNNING);
            Lock lock = repository.findLock(runId).orElseThrow();
            lock.lock();
            try {
                Run run = repository.findById(runId).orElseThrow();
                ReadinessOracle.assertInvariants(run, workflowService.getWorkflow(run.workflowName()));
            } finally {
                lock.unlock();
            }
        }
    }

    private void work(String workerId, Random random, List<String> runIds, Set<Attempt> claimed,
                      Set<Attempt> completed, Queue<String> problems, long deadline) {
        List<Attempt> done = new ArrayList<>();
        while (System.currentTimeMillis() < deadline) {
            if (allFinished(runIds)) {
                return;
            }
            int maxCount = 1 + random.nextInt(3);
            List<Attempt> mine = new ArrayList<>();
            if (random.nextBoolean()) {
                for (DispatchedStep step : dispatchService.claim(workerId, maxCount)) {
                    mine.add(new Attempt(step.runId(), step.stepId(), step.attemptNumber()));
                }
            } else {
                String runId = runIds.get(random.nextInt(runIds.size()));
                for (ClaimedStep step : runService.claim(runId, workerId, maxCount)) {
                    mine.add(new Attempt(runId, step.stepId(), step.attemptNumber()));
                }
            }
            for (Attempt attempt : mine) {
                if (!claimed.add(attempt)) {
                    problems.add("claimed twice: " + attempt);
                }
            }
            for (Attempt attempt : mine) {
                String result = random.nextInt(10) < 8 ? "success" : "fail";
                CompletionOutcome outcome = runService.complete(
                        attempt.runId(), attempt.stepId(), workerId, attempt.attemptNumber(), result);
                assertThat(outcome.stepId()).isEqualTo(attempt.stepId());
                if (!completed.add(attempt)) {
                    problems.add("completed twice: " + attempt);
                }
                done.add(attempt);
            }
            if (!done.isEmpty() && random.nextInt(5) == 0) {
                repeatCompletion(workerId, done.get(random.nextInt(done.size())), problems);
            }
        }
        problems.add(workerId + ": deadline reached before every run finished");
    }

    /** Completing an attempt already completed must be rejected (D-019), whatever the step has done since. */
    private void repeatCompletion(String workerId, Attempt attempt, Queue<String> problems) {
        try {
            runService.complete(attempt.runId(), attempt.stepId(), workerId, attempt.attemptNumber(), "success");
            problems.add("a repeated completion was accepted: " + attempt);
        } catch (DomainException e) {
            if (!STALE_COMPLETION_CODES.contains(e.code())) {
                problems.add("a repeated completion got " + e.code() + ": " + attempt);
            }
        }
    }

    private boolean allFinished(List<String> runIds) {
        return runIds.stream().allMatch(runId -> runService.getSummary(runId).runStatus() != RunStatus.RUNNING);
    }

    private void registerWorkflows() {
        workflowService.register(new WorkflowDefinitionDraft("chain", List.of(
                new StepDefinitionDraft("a", 1, 2, List.of()),
                new StepDefinitionDraft("b", 1, 2, List.of("a")),
                new StepDefinitionDraft("c", 1, 2, List.of("b")),
                new StepDefinitionDraft("d", 1, 2, List.of("c")))));
        workflowService.register(new WorkflowDefinitionDraft("diamond", List.of(
                new StepDefinitionDraft("a", 1, 3, List.of()),
                new StepDefinitionDraft("b", 2, 3, List.of("a")),
                new StepDefinitionDraft("c", 1, 3, List.of("a")),
                new StepDefinitionDraft("d", 1, 3, List.of("b", "c")))));
        List<StepDefinitionDraft> fanOut = new ArrayList<>();
        fanOut.add(new StepDefinitionDraft("root", 5, 3, List.of()));
        for (int i = 0; i < 49; i++) {
            fanOut.add(new StepDefinitionDraft("leaf-%02d".formatted(i), i % 4, 2, List.of("root")));
        }
        workflowService.register(new WorkflowDefinitionDraft("fan-out", fanOut));
    }
}
