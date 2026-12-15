package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

// No Spring: the services are built by hand, each test with its own storage.
class DispatchServiceTest {

    private WorkflowService workflowService;
    private TryClaimRecordingRunService runService;
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        runService = new TryClaimRecordingRunService(workflowService, new InMemoryRunRepository());
        dispatchService = new DispatchService(runService);
        registerIndependent("three", 3);
        registerIndependent("one", 1);
        registerIndependent("hundred", 100);
    }

    @Test
    @DisplayName("T-91 (U) two ready runs of 3 steps, maxCount 4: run-1, run-2, run-1, run-2, each run's steps in claim order")
    void runsTakeTurns() {
        start("three", "r1");
        start("three", "r2");

        assertThat(dispatchService.claim("w1", 4)).containsExactly(
                new DispatchedStep("run-1", "s0", 1),
                new DispatchedStep("run-2", "s0", 1),
                new DispatchedStep("run-1", "s1", 1),
                new DispatchedStep("run-2", "s1", 1));
    }

    @Test
    @DisplayName("T-92 run A with 100 runnable steps, run B with 1: B's step comes in the second claim of maxCount 1")
    void bigRunDoesNotHoldUpSmallRun() {
        String a = start("hundred", "r1");
        String b = start("one", "r2");

        assertThat(dispatchService.claim("w1", 1)).extracting(DispatchedStep::runId).containsExactly(a);
        assertThat(dispatchService.claim("w1", 1)).containsExactly(new DispatchedStep(b, "s0", 1));
    }

    @Test
    @DisplayName("T-93 X and Y served earlier, then Z started: claims of maxCount 1 serve Z, X, Y, Z, X, Y")
    void leastRecentlyServedFirst() {
        String x = start("hundred", "r1");
        String y = start("hundred", "r2");
        assertThat(claimOneRunId()).isEqualTo(x);
        assertThat(claimOneRunId()).isEqualTo(y);
        String z = start("hundred", "r3");

        List<String> served = IntStream.range(0, 6).mapToObj(i -> claimOneRunId()).toList();

        assertThat(served).containsExactly(z, x, y, z, x, y);
    }

    @Test
    @DisplayName("T-93 (ties) two never-served ready runs: the smaller runId comes first")
    void tieBySmallerRunId() {
        start("three", "r1");
        start("three", "r2");

        assertThat(claimOneRunId()).isEqualTo("run-1");
    }

    @Test
    @DisplayName("T-93 (ties) D-064 runId is compared as text: run-10 comes before run-2")
    void tieByRunIdAsText() {
        for (int i = 1; i <= 10; i++) {
            String runId = start("one", "r" + i);
            if (!runId.equals("run-2") && !runId.equals("run-10")) {
                runService.claim(runId, "w0", 1); // the per-run claim leaves lastServed alone
            }
        }

        assertThat(claimOneRunId()).isEqualTo("run-10");
        assertThat(claimOneRunId()).isEqualTo("run-2");
    }

    @Test
    @DisplayName("T-95 (U) no runs at all: []")
    void noRuns() {
        assertThat(dispatchService.claim("w1", 5)).isEmpty();
    }

    @Test
    @DisplayName("T-95 (U) runs that are all drained or finished: []")
    void nothingRunnable() {
        String drained = start("one", "r1");
        runService.claim(drained, "w1", 1);
        String finished = start("one", "r2");
        runService.claim(finished, "w1", 1);
        runService.complete(finished, "s0", "w1", 1, "success");

        assertThat(dispatchService.claim("w1", 5)).isEmpty();
    }

    @Test
    @DisplayName("T-96 (U) blank workerId is WORKER_ID_REQUIRED, 129 characters is ID_TOO_LONG")
    void workerIdChecked() {
        assertRejected(() -> dispatchService.claim(" ", 1), ErrorCode.WORKER_ID_REQUIRED);
        assertRejected(() -> dispatchService.claim(null, 1), ErrorCode.WORKER_ID_REQUIRED);
        assertRejected(() -> dispatchService.claim("w".repeat(129), 1), ErrorCode.ID_TOO_LONG);
    }

    @Test
    @DisplayName("T-96 (U) maxCount null, 0 or -1 is INVALID_MAX_COUNT")
    void maxCountChecked() {
        assertRejected(() -> dispatchService.claim("w1", null), ErrorCode.INVALID_MAX_COUNT);
        assertRejected(() -> dispatchService.claim("w1", 0), ErrorCode.INVALID_MAX_COUNT);
        assertRejected(() -> dispatchService.claim("w1", -1), ErrorCode.INVALID_MAX_COUNT);
    }

    @Test
    @DisplayName("T-96 (U) blank workerId with maxCount 0 is WORKER_ID_REQUIRED, and a rejected claim changes no step")
    void checkOrderAndNoChange() {
        String runId = start("three", "r1");
        RunSummary before = runService.getSummary(runId);

        assertRejected(() -> dispatchService.claim(" ", 0), ErrorCode.WORKER_ID_REQUIRED);
        assertRejected(() -> dispatchService.claim("w1", 0), ErrorCode.INVALID_MAX_COUNT);

        assertThat(runService.getSummary(runId)).isEqualTo(before);
        assertThat(runService.tryClaimCalls).isEmpty();
    }

    @Test
    @DisplayName("passes: a maxCount above every runnable step claims each once, and a run that gave nothing is not tried again")
    void passesStopWhenDry() {
        String a = start("three", "r1");
        String b = start("one", "r2");

        assertThat(dispatchService.claim("w1", 10)).containsExactly(
                new DispatchedStep(a, "s0", 1),
                new DispatchedStep(b, "s0", 1),
                new DispatchedStep(a, "s1", 1),
                new DispatchedStep(a, "s2", 1));
        // Pass 2: b gives nothing, so pass 3 tries only a; pass 4 claims nothing and ends the claim.
        assertThat(runService.tryClaimCalls).containsExactly(a, b, a, b, a, a);
    }

    @Test
    @DisplayName("T-97 randomized, one thread: NFR-22 and NFR-23 hold after every claim from any run")
    void randomizedTurnOrder() {
        for (long seed = 1; seed <= 200; seed++) {
            new RandomizedScenario(seed).run();
        }
    }

    private String claimOneRunId() {
        List<DispatchedStep> claimed = dispatchService.claim("w1", 1);
        assertThat(claimed).hasSize(1);
        return claimed.get(0).runId();
    }

    private String start(String workflowName, String requestId) {
        return runService.startRun(workflowName, requestId).runId();
    }

    /** Steps s0, s1, ... with no dependencies, in claim order by priority. */
    private void registerIndependent(String workflowName, int stepCount) {
        workflowService.register(new WorkflowDefinitionDraft(workflowName, IntStream.range(0, stepCount)
                .mapToObj(i -> new StepDefinitionDraft("s" + i, stepCount - i, 1, List.of()))
                .toList()));
    }

    private static void assertRejected(Executable claim, ErrorCode expectedCode) {
        DomainException exception = catchThrowableOfType(DomainException.class, claim::execute);
        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(expectedCode);
    }

    /** Records the run of every {@code tryClaim}, in call order. */
    private static final class TryClaimRecordingRunService extends RunService {

        final List<String> tryClaimCalls = new ArrayList<>();

        TryClaimRecordingRunService(WorkflowService workflowService, RunRepository repository) {
            super(workflowService, repository, new RunIdGenerator(), new SimpleMeterRegistry());
        }

        @Override
        public List<ClaimedStep> tryClaim(String runId, String workerId, int maxCount) {
            tryClaimCalls.add(runId);
            return super.tryClaim(runId, workerId, maxCount);
        }
    }

    /**
     * Random small DAGs, started at random times, with a random mix of claims from any run and completions.
     * Checks NFR-22 and NFR-23 against an oracle that replays every turn (D-065: claims here never overlap).
     */
    private static final class RandomizedScenario {

        private static final int MAX_RUNS = 6;

        private final long seed;
        private final Random random;
        private final WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        private final RunService runService =
                new RunService(workflowService, new InMemoryRunRepository(), new RunIdGenerator(), new SimpleMeterRegistry());
        private final DispatchService dispatchService = new DispatchService(runService);
        private final List<String> runIds = new ArrayList<>();
        private final List<DispatchedClaim> inProgress = new ArrayList<>();
        /** waiting run → (other run → turns it got while the waiting run waited). */
        private final Map<String, Map<String, Integer>> turnsWhileWaiting = new HashMap<>();

        RandomizedScenario(long seed) {
            this.seed = seed;
            this.random = new Random(seed);
        }

        void run() {
            int startRuns = 2 + random.nextInt(3);
            for (int i = 0; i < startRuns; i++) {
                startRandomRun();
            }
            for (int iteration = 0; iteration < 2_000; iteration++) {
                if (runIds.size() < MAX_RUNS && random.nextInt(10) == 0) {
                    startRandomRun();
                }
                if (!inProgress.isEmpty() && random.nextBoolean()) {
                    completeRandomStep();
                    continue;
                }
                Set<String> readyBefore = new HashSet<>(runService.runsWithRunnableSteps());
                if (readyBefore.isEmpty() && inProgress.isEmpty()) {
                    if (runIds.size() == MAX_RUNS) {
                        break;
                    }
                    continue;
                }
                claimAndCheck(readyBefore);
            }
            assertThat(runIds).as("seed %d", seed).allSatisfy(runId ->
                    assertThat(runService.getSummary(runId).runStatus()).as("seed %d %s", seed, runId)
                            .isIn(RunStatus.SUCCEEDED, RunStatus.FAILED));
        }

        private void claimAndCheck(Set<String> readyBefore) {
            // A run that stopped being ready no longer waits; one that just became ready starts waiting now.
            turnsWhileWaiting.keySet().retainAll(readyBefore);
            readyBefore.forEach(runId -> turnsWhileWaiting.computeIfAbsent(runId, id -> new HashMap<>()));

            String workerId = "w" + random.nextInt(3);
            List<DispatchedStep> claimed = dispatchService.claim(workerId, 1 + random.nextInt(5));

            if (!readyBefore.isEmpty()) {
                assertThat(claimed).as("NFR-22 seed %d", seed).isNotEmpty();
            }
            Set<String> readyAfter = new HashSet<>(runService.runsWithRunnableSteps());
            Map<String, Integer> lastTurn = new HashMap<>();
            for (int i = 0; i < claimed.size(); i++) {
                lastTurn.put(claimed.get(i).runId(), i);
            }
            for (int i = 0; i < claimed.size(); i++) {
                DispatchedStep step = claimed.get(i);
                inProgress.add(new DispatchedClaim(step, workerId));
                String served = step.runId();
                turnsWhileWaiting.computeIfAbsent(served, id -> new HashMap<>()).clear();
                for (Map.Entry<String, Map<String, Integer>> waiting : turnsWhileWaiting.entrySet()) {
                    String waitingRunId = waiting.getKey();
                    if (waitingRunId.equals(served) || !stillWaiting(waitingRunId, i, lastTurn, readyAfter)) {
                        continue;
                    }
                    int turns = waiting.getValue().merge(served, 1, Integer::sum);
                    assertThat(turns).as("NFR-23 seed %d: %s got two turns while %s waited", seed, served,
                            waitingRunId).isLessThan(2);
                }
            }
            turnsWhileWaiting.keySet().retainAll(readyAfter);
        }

        /**
         * Whether a run that was ready when the claim began was still waiting at turn {@code i}. Claims change only
         * the run they claim from, so a run stops being ready only through its own last turn in this claim.
         */
        private static boolean stillWaiting(
                String runId, int i, Map<String, Integer> lastTurn, Set<String> readyAfter) {
            Integer last = lastTurn.get(runId);
            return last == null || i < last || readyAfter.contains(runId);
        }

        private void completeRandomStep() {
            DispatchedClaim claim = inProgress.remove(random.nextInt(inProgress.size()));
            DispatchedStep step = claim.step();
            runService.complete(step.runId(), step.stepId(), claim.workerId(), step.attemptNumber(),
                    random.nextInt(10) < 7 ? "success" : "fail");
        }

        private void startRandomRun() {
            String workflowName = "wf" + runIds.size();
            int stepCount = 1 + random.nextInt(6);
            List<StepDefinitionDraft> steps = new ArrayList<>();
            for (int i = 0; i < stepCount; i++) {
                List<String> dependencies = new ArrayList<>();
                for (int j = 0; j < i; j++) {
                    if (random.nextInt(10) < 3) {
                        dependencies.add("s" + j);
                    }
                }
                steps.add(new StepDefinitionDraft("s" + i, random.nextInt(4), 1 + random.nextInt(3), dependencies));
            }
            workflowService.register(new WorkflowDefinitionDraft(workflowName, steps));
            runIds.add(runService.startRun(workflowName, "r").runId());
        }

        private record DispatchedClaim(DispatchedStep step, String workerId) {
        }
    }
}
