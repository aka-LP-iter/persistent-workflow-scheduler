package com.kjhaveri.scheduler.application;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-107: a timing sanity check against NFR-9 (p99 under 50 ms), at the service level without HTTP. Operations here take
 * microseconds, so 50 ms is a lenient bound that only a real complexity bug would break. The numbers are logged once
 * and recorded in the slice's progress and handoff; nothing is tuned from them. No Spring: services built by hand.
 */
class PerformanceSanityTest {

    private static final org.slf4j.Logger results = LoggerFactory.getLogger(PerformanceSanityTest.class);
    private static final long P99_LIMIT_NANOS = 50_000_000L;
    private static final int WARM_UP = 200;
    private static final int TIMED = 1_000;

    private final Logger runServiceLogger = (Logger) LoggerFactory.getLogger(RunService.class);
    private Level savedLevel;
    private WorkflowService workflowService;
    private RunService runService;
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        // One log line per transition would dominate the timings.
        savedLevel = runServiceLogger.getLevel();
        runServiceLogger.setLevel(Level.WARN);
        workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        runService = new RunService(workflowService, new InMemoryRunRepository(), new RunIdGenerator(), new SimpleMeterRegistry());
        dispatchService = new DispatchService(runService);
    }

    @AfterEach
    void tearDown() {
        runServiceLogger.setLevel(savedLevel);
    }

    @Test
    @DisplayName("T-107 (a) 1,000-step workflow: claim, complete and summary each have p99 under 50 ms")
    void wideWorkflow() {
        register("wide", independentSteps(1_000));
        String warmUpRun = runService.startRun("wide", "warm-up").runId();
        for (int i = 0; i < WARM_UP; i++) {
            ClaimedStep step = runService.claim(warmUpRun, "w1", 1).getFirst();
            runService.complete(warmUpRun, step.stepId(), "w1", step.attemptNumber(), "success");
            runService.getSummary(warmUpRun);
        }
        String runId = runService.startRun("wide", "timed").runId();

        List<ClaimedStep> claimed = new ArrayList<>();
        long[] claims = time(TIMED, i -> claimed.add(runService.claim(runId, "w1", 1).getFirst()));
        long[] completions = time(TIMED, i -> runService.complete(
                runId, claimed.get(i).stepId(), "w1", claimed.get(i).attemptNumber(), "success"));
        long[] summaries = time(TIMED, i -> runService.getSummary(runId));

        assertP99("(a) claim, 1,000-step workflow", claims);
        assertP99("(a) complete", completions);
        assertP99("(a) summary", summaries);
    }

    @Test
    @DisplayName("T-107 (b) a final fail of a root that blocks 999 steps has p99 under 50 ms")
    void cascadeOf999() {
        List<StepDefinitionDraft> steps = new ArrayList<>();
        steps.add(new StepDefinitionDraft("root", 1, 1, List.of()));
        for (int i = 0; i < 999; i++) {
            steps.add(new StepDefinitionDraft("leaf-%03d".formatted(i), 1, 1, List.of("root")));
        }
        register("fan-out", steps);
        int runs = 20;
        List<String> runIds = new ArrayList<>();
        for (int i = 0; i < runs; i++) {
            String runId = runService.startRun("fan-out", "req-" + i).runId();
            runService.claim(runId, "w1", 1);
            runIds.add(runId);
        }

        long[] failures = time(runs, i -> runService.complete(runIds.get(i), "root", "w1", 1, "fail"));

        assertP99("(b) final fail blocking 999 steps", failures);
    }

    @Test
    @DisplayName("T-107 (c) a claim from any run with 1,000 ready runs has p99 under 50 ms")
    void claimFromAnyRun() {
        register("ten", independentSteps(10));
        startRuns("ten", 1_000);
        time(WARM_UP, i -> dispatchService.claim("w1", 1));

        long[] claims = time(TIMED, i -> dispatchService.claim("w1", 1));

        assertP99("(c) claim from any run, 1,000 ready runs", claims);
    }

    @Test
    @DisplayName("T-107 (d) recorded only: as (c) with 10,000 finished runs added")
    void claimFromAnyRunWithFinishedRuns() {
        register("one", independentSteps(1));
        for (int i = 0; i < 10_000; i++) {
            String runId = runService.startRun("one", "done-" + i).runId();
            runService.claim(runId, "w0", 1);
            runService.complete(runId, "s0000", "w0", 1, "success");
        }
        register("ten", independentSteps(10));
        startRuns("ten", 1_000);
        time(WARM_UP, i -> dispatchService.claim("w1", 1));

        long[] claims = time(TIMED, i -> dispatchService.claim("w1", 1));

        // Not asserted (handoff 05b): every claim from any run still lists the finished runs (D-063).
        record("(d) as (c) plus 10,000 finished runs (recorded only)", claims);
    }

    private interface Operation {
        void run(int i);
    }

    private static long[] time(int count, Operation operation) {
        long[] nanos = new long[count];
        for (int i = 0; i < count; i++) {
            long start = System.nanoTime();
            operation.run(i);
            nanos[i] = System.nanoTime() - start;
        }
        return nanos;
    }

    private static void assertP99(String label, long[] nanos) {
        long p99 = record(label, nanos);
        assertThat(p99).as("%s p99 in ns", label).isLessThan(P99_LIMIT_NANOS);
    }

    /** Logs p50 and p99 in microseconds and returns p99 in nanoseconds. */
    private static long record(String label, long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        long p50 = percentile(sorted, 50);
        long p99 = percentile(sorted, 99);
        results.info("event=timing case=\"{}\" count={} p50_us={} p99_us={}",
                label, sorted.length, p50 / 1_000, p99 / 1_000);
        return p99;
    }

    /** Nearest-rank percentile of a sorted array. */
    private static long percentile(long[] sorted, int percent) {
        int rank = (int) Math.ceil(percent / 100.0 * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }

    private void register(String workflowName, List<StepDefinitionDraft> steps) {
        workflowService.register(new WorkflowDefinitionDraft(workflowName, steps));
    }

    private void startRuns(String workflowName, int count) {
        for (int i = 0; i < count; i++) {
            runService.startRun(workflowName, "req-" + i);
        }
    }

    private static List<StepDefinitionDraft> independentSteps(int count) {
        List<StepDefinitionDraft> steps = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            steps.add(new StepDefinitionDraft("s%04d".formatted(i), i % 7, 1, List.of()));
        }
        return steps;
    }
}
