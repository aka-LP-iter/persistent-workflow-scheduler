package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.CompletionOutcome;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.StepStatus;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-115: {@link RunService} works unchanged over a store that keeps only snapshots and rebuilds the run on every
 * load (D-072), as a database adapter would. Compared call by call with the in-memory store.
 */
class SnapshotStoreTest {

    private static final WorkflowDefinitionDraft MODEL_PUBLISH = new WorkflowDefinitionDraft("model-publish", List.of(
            new StepDefinitionDraft("load-model", 10, 1, List.of()),
            new StepDefinitionDraft("validate-schema", 9, 2, List.of("load-model")),
            new StepDefinitionDraft("write-audit", 5, 1, List.of("load-model")),
            new StepDefinitionDraft("persist-metadata", 8, 1, List.of("validate-schema")),
            new StepDefinitionDraft("publish-event", 7, 1, List.of("persist-metadata", "write-audit"))));

    @Test
    @DisplayName("T-115 the exercise's example runs to succeeded over a snapshot-only store")
    void exerciseExample() {
        RunService runService = runService(new SnapshotRunRepository());

        String runId = runService.startRun("model-publish", "req-1001").runId();
        assertThat(runService.claim(runId, "worker-a", 2)).containsExactly(new ClaimedStep("load-model", 1));
        runService.complete(runId, "load-model", "worker-a", 1, "success");
        assertThat(runService.claim(runId, "worker-a", 2))
                .containsExactly(new ClaimedStep("validate-schema", 1), new ClaimedStep("write-audit", 1));
        runService.complete(runId, "validate-schema", "worker-a", 1, "success");
        runService.complete(runId, "write-audit", "worker-a", 1, "success");
        assertThat(runService.claim(runId, "worker-b", 2)).containsExactly(new ClaimedStep("persist-metadata", 1));
        runService.complete(runId, "persist-metadata", "worker-b", 1, "success");
        assertThat(runService.claim(runId, "worker-b", 2)).containsExactly(new ClaimedStep("publish-event", 1));

        CompletionOutcome last = runService.complete(runId, "publish-event", "worker-b", 1, "success");

        assertThat(last.runStatus()).isEqualTo(RunStatus.SUCCEEDED);
        RunSummary summary = runService.getSummary(runId);
        assertThat(summary.runStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(summary.steps()).extracting(RunSummary.Step::status).containsOnly(StepStatus.SUCCEEDED);
        assertThat(runService.claim(runId, "worker-a", 2)).isEmpty();
    }

    @Test
    @DisplayName("T-115 the exercise's failure variant gives the same results over a snapshot-only store")
    void exerciseFailureVariant() {
        RunService runService = runService(new SnapshotRunRepository());

        String runId = runService.startRun("model-publish", "req-1001").runId();
        assertThat(runService.startRun("model-publish", "req-1001").runId()).isEqualTo(runId);
        assertThat(runService.claim(runId, "worker-a", 2)).containsExactly(new ClaimedStep("load-model", 1));
        runService.complete(runId, "load-model", "worker-a", 1, "success");
        assertThat(runService.claim(runId, "worker-a", 2))
                .containsExactly(new ClaimedStep("validate-schema", 1), new ClaimedStep("write-audit", 1));
        runService.complete(runId, "write-audit", "worker-a", 1, "success");
        runService.complete(runId, "validate-schema", "worker-a", 1, "fail");
        assertThat(runService.claim(runId, "worker-b", 2)).containsExactly(new ClaimedStep("validate-schema", 2));

        CompletionOutcome last = runService.complete(runId, "validate-schema", "worker-b", 2, "fail");

        assertThat(last.blockedStepIds()).containsExactly("persist-metadata", "publish-event");
        RunSummary summary = runService.getSummary(runId);
        assertThat(summary.runStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(summary.steps()).extracting(RunSummary.Step::status).containsExactly(
                StepStatus.SUCCEEDED, StepStatus.BLOCKED, StepStatus.BLOCKED, StepStatus.FAILED, StepStatus.SUCCEEDED);
    }

    @ParameterizedTest(name = "T-115 seed {0}: random claims and completions give the same results over both stores")
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    void sameResultsAsInMemory(long seed) {
        RunService inMemory = runService(new InMemoryRunRepository());
        RunService snapshots = runService(new SnapshotRunRepository());
        Random random = new Random(seed);
        List<String> runIds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String runId = inMemory.startRun("model-publish", "req-" + i).runId();
            assertThat(snapshots.startRun("model-publish", "req-" + i).runId()).isEqualTo(runId);
            runIds.add(runId);
        }

        for (int operation = 0; operation < 300; operation++) {
            String runId = runIds.get(random.nextInt(runIds.size()));
            List<RunSummary.Step> inProgress = inMemory.getSummary(runId).steps().stream()
                    .filter(step -> step.status() == StepStatus.IN_PROGRESS)
                    .toList();
            if (inProgress.isEmpty() || random.nextBoolean()) {
                String workerId = "w" + random.nextInt(3);
                int maxCount = 1 + random.nextInt(3);
                assertThat(snapshots.claim(runId, workerId, maxCount))
                        .isEqualTo(inMemory.claim(runId, workerId, maxCount));
            } else {
                RunSummary.Step step = inProgress.get(random.nextInt(inProgress.size()));
                String result = random.nextInt(10) < 7 ? "success" : "fail";
                // Now and then a wrong attempt, so rejections are compared too.
                int attempt = random.nextInt(10) == 0 ? step.attemptCount() + 1 : step.attemptCount();
                assertThat(outcome(() -> snapshots.complete(runId, step.stepId(), step.lastWorkerId(), attempt, result)))
                        .isEqualTo(outcome(() -> inMemory.complete(runId, step.stepId(), step.lastWorkerId(), attempt, result)));
            }
            assertThat(snapshots.getSummary(runId)).isEqualTo(inMemory.getSummary(runId));
            assertThat(snapshots.runsWithRunnableSteps()).containsExactlyInAnyOrderElementsOf(inMemory.runsWithRunnableSteps());
        }
    }

    private static RunService runService(RunRepository repository) {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(MODEL_PUBLISH);
        return new RunService(workflowService, repository, new RunIdGenerator(), new SimpleMeterRegistry());
    }

    /** The outcome, or the rejection's error code. */
    private static Object outcome(Supplier<CompletionOutcome> completion) {
        try {
            return completion.get();
        } catch (DomainException rejected) {
            return rejected.code();
        }
    }
}
