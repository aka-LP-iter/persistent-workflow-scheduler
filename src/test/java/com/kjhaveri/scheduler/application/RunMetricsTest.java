package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// NFR-16, D-071: the counters RunService records after a change is applied. No Spring.
class RunMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private RunService runService;
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        // a (2 attempts) and b are ready at once; c and d depend on b.
        workflowService.register(new WorkflowDefinitionDraft("wf", List.of(
                new StepDefinitionDraft("a", 2, 2, List.of()),
                new StepDefinitionDraft("b", 1, 1, List.of()),
                new StepDefinitionDraft("c", 1, 1, List.of("b")),
                new StepDefinitionDraft("d", 1, 1, List.of("c")))));
        runService = new RunService(workflowService, new InMemoryRunRepository(), new RunIdGenerator(), registry);
        dispatchService = new DispatchService(runService);
    }

    @Test
    @DisplayName("T-108 (U) a claim of 2 steps adds 2 to scheduler.claims; a claim of none adds nothing")
    void claimsCountSteps() {
        String runId = runService.startRun("wf", "r1").runId();

        runService.claim(runId, "w1", 2);
        runService.claim(runId, "w1", 2);

        assertThat(count("scheduler.claims")).isEqualTo(2);
    }

    @Test
    @DisplayName("T-108 (U) a claim from any run counts too, through tryClaim")
    void claimsFromAnyRunCount() {
        runService.startRun("wf", "r1");

        dispatchService.claim("w1", 2);

        assertThat(count("scheduler.claims")).isEqualTo(2);
    }

    @Test
    @DisplayName("T-108 (U) a success adds to completions{result=success} only")
    void success() {
        String runId = runService.startRun("wf", "r1").runId();
        runService.claim(runId, "w1", 2);

        runService.complete(runId, "a", "w1", 1, "success");

        assertThat(completions("success")).isEqualTo(1);
        assertThat(completions("fail")).isZero();
        assertThat(count("scheduler.retries")).isZero();
        assertThat(count("scheduler.steps.failed")).isZero();
    }

    @Test
    @DisplayName("T-108 (U) a fail with attempts left adds to completions{result=fail} and retries")
    void retryableFail() {
        String runId = runService.startRun("wf", "r1").runId();
        runService.claim(runId, "w1", 2);

        runService.complete(runId, "a", "w1", 1, "fail");

        assertThat(completions("fail")).isEqualTo(1);
        assertThat(count("scheduler.retries")).isEqualTo(1);
        assertThat(count("scheduler.steps.failed")).isZero();
        assertThat(count("scheduler.steps.blocked")).isZero();
    }

    @Test
    @DisplayName("T-108 (U) a final fail that blocks 2 steps adds 1 to steps.failed and 2 to steps.blocked")
    void finalFailBlocks() {
        String runId = runService.startRun("wf", "r1").runId();
        runService.claim(runId, "w1", 2);

        runService.complete(runId, "b", "w1", 1, "fail");

        assertThat(completions("fail")).isEqualTo(1);
        assertThat(count("scheduler.retries")).isZero();
        assertThat(count("scheduler.steps.failed")).isEqualTo(1);
        assertThat(count("scheduler.steps.blocked")).isEqualTo(2);
    }

    @Test
    @DisplayName("T-108 (U) a rejected completion changes no counter")
    void rejectedCompletion() {
        String runId = runService.startRun("wf", "r1").runId();
        runService.claim(runId, "w1", 2);

        assertThatThrownBy(() -> runService.complete(runId, "a", "w2", 1, "fail"))
                .isInstanceOf(DomainException.class);

        assertThat(completions("success")).isZero();
        assertThat(completions("fail")).isZero();
        assertThat(count("scheduler.retries")).isZero();
        assertThat(count("scheduler.steps.failed")).isZero();
        assertThat(count("scheduler.steps.blocked")).isZero();
    }

    private double count(String name) {
        return registry.get(name).counter().count();
    }

    private double completions(String result) {
        return registry.get("scheduler.completions").tag("result", result).counter().count();
    }
}
