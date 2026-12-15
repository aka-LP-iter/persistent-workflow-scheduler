package com.kjhaveri.scheduler.application;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import com.kjhaveri.scheduler.persistence.InMemoryWorkflowDefinitionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

// T-76, D-061: each transition is logged once, under the run's lock, before the call returns. T-81, T-88, D-062: T5.
class RunServiceLogTest {

    private final RecordingRunRepository repository = new RecordingRunRepository();
    private final Logger logger = (Logger) LoggerFactory.getLogger(RunService.class);
    private final LockCheckingAppender appender = new LockCheckingAppender();
    private RunService runService;
    private String runId;

    @BeforeEach
    void setUp() {
        WorkflowService workflowService = new WorkflowService(new InMemoryWorkflowDefinitionRepository());
        workflowService.register(new WorkflowDefinitionDraft("wf", List.of(
                new StepDefinitionDraft("a", 2, 2, List.of()),
                new StepDefinitionDraft("b", 1, 1, List.of()))));
        workflowService.register(new WorkflowDefinitionDraft("chain", List.of(
                new StepDefinitionDraft("a", 1, 1, List.of()),
                new StepDefinitionDraft("b", 1, 1, List.of("a")),
                new StepDefinitionDraft("c", 1, 1, List.of("b")))));
        workflowService.register(new WorkflowDefinitionDraft("diamond", List.of(
                new StepDefinitionDraft("a", 1, 1, List.of()),
                new StepDefinitionDraft("b", 2, 1, List.of("a")),
                new StepDefinitionDraft("c", 1, 1, List.of("a")),
                new StepDefinitionDraft("d", 1, 1, List.of("b", "c")))));
        runService = new RunService(workflowService, repository, new RunIdGenerator(), new SimpleMeterRegistry());
        runId = runService.startRun("wf", "r1").runId();
        appender.lock = (ReentrantLock) repository.findLock(runId).orElseThrow();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("T-76 a claim and a completion each log one line per transition, under the run lock, in order (D-061)")
    void linesWrittenUnderLockInOrder() {
        runService.claim(runId, "w1", 2);
        assertThat(appender.lines).hasSize(2);

        runService.complete(runId, "a", "w1", 1, "fail");
        runService.claim(runId, "w2", 1);

        assertThat(appender.lines).containsExactly(
                "event=step_transition runId=run-1 stepId=a workerId=w1 attemptNumber=1 from=pending to=in_progress",
                "event=step_transition runId=run-1 stepId=b workerId=w1 attemptNumber=1 from=pending to=in_progress",
                "event=step_transition runId=run-1 stepId=a workerId=w1 attemptNumber=1 from=in_progress to=pending",
                "event=step_transition runId=run-1 stepId=a workerId=w2 attemptNumber=2 from=pending to=in_progress");
        assertThat(appender.heldLock).containsOnly(true);
    }

    @Test
    @DisplayName("T-76 a rejected completion logs nothing (D-061)")
    void rejectedCompletionLogsNothing() {
        runService.claim(runId, "w1", 1);
        appender.lines.clear();

        DomainException exception =
                catchThrowableOfType(DomainException.class, () -> runService.complete(runId, "a", "w2", 1, "success"));

        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo(ErrorCode.WORKER_MISMATCH);
        assertThat(appender.lines).isEmpty();
    }

    @Test
    @DisplayName("T-81 (log) chain a→b→c, a fails for good: a's failure line, then b and c pending→blocked, under the lock")
    void blockedStepsLoggedAfterFailure() {
        String chainRunId = startWatchedRun("chain");
        runService.claim(chainRunId, "w1", 1);
        appender.lines.clear();

        runService.complete(chainRunId, "a", "w1", 1, "fail");

        assertThat(appender.lines).containsExactly(
                "event=step_transition runId=run-2 stepId=a workerId=w1 attemptNumber=1 from=in_progress to=failed",
                "event=step_transition runId=run-2 stepId=b workerId= attemptNumber=0 from=pending to=blocked",
                "event=step_transition runId=run-2 stepId=c workerId= attemptNumber=0 from=pending to=blocked");
        assertThat(appender.heldLock).containsOnly(true);
    }

    @Test
    @DisplayName("T-88 (log) diamond, a second final failure logs only its own line, none for the already blocked d")
    void secondFailureLogsOnlyItsOwnLine() {
        String diamondRunId = startWatchedRun("diamond");
        runService.claim(diamondRunId, "w1", 1);
        runService.complete(diamondRunId, "a", "w1", 1, "success");
        runService.claim(diamondRunId, "w1", 2);
        runService.complete(diamondRunId, "b", "w1", 1, "fail");
        appender.lines.clear();

        runService.complete(diamondRunId, "c", "w1", 1, "fail");

        assertThat(appender.lines).containsExactly(
                "event=step_transition runId=run-2 stepId=c workerId=w1 attemptNumber=1 from=in_progress to=failed");
    }

    @Test
    @DisplayName("T-106 one claim and one completion log one step_transition line each, with all six fields (NFR-14)")
    void eachTransitionLineHasAllFields() {
        LogCapture capture = LogCapture.attach();
        try {
            runService.claim(runId, "w1", 1);
            runService.complete(runId, "a", "w1", 1, "success");
        } finally {
            capture.detach();
        }

        assertThat(capture.lines()).hasSize(2);
        assertThat(capture.lines()).allSatisfy(line -> assertThat(fieldsOf(line)).containsOnlyKeys(
                "event", "runId", "stepId", "workerId", "attemptNumber", "from", "to"));
        assertThat(fieldsOf(capture.lines().get(0))).containsEntry("event", "step_transition")
                .containsEntry("runId", "run-1").containsEntry("stepId", "a").containsEntry("workerId", "w1")
                .containsEntry("attemptNumber", "1").containsEntry("from", "pending").containsEntry("to", "in_progress");
        assertThat(fieldsOf(capture.lines().get(1))).containsEntry("from", "in_progress").containsEntry("to", "succeeded");
    }

    @Test
    @DisplayName("T-106 a workerId with a line feed or carriage return still gives one line per transition, escaped (D-045)")
    void lineBreakInWorkerIdIsEscaped() {
        LogCapture capture = LogCapture.attach();
        try {
            runService.claim(runId, "w\nevent=step_transition", 1);
            runService.complete(runId, "a", "w\nevent=step_transition", 1, "success");
            runService.claim(runId, "w\r\nx", 1);
        } finally {
            capture.detach();
        }

        assertThat(capture.lines()).hasSize(3);
        assertThat(capture.lines()).noneMatch(line -> line.contains("\n") || line.contains("\r"));
        assertThat(capture.lines()).allMatch(line -> line.startsWith("event=step_transition "));
        assertThat(fieldsOf(capture.lines().get(0))).containsEntry("workerId", "w\\nevent=step_transition");
        assertThat(fieldsOf(capture.lines().get(1))).containsEntry("workerId", "w\\nevent=step_transition");
        assertThat(fieldsOf(capture.lines().get(2))).containsEntry("workerId", "w\\r\\nx");
    }

    /** Splits a log line into its {@code key=value} fields; a repeated key fails the test. */
    private static Map<String, String> fieldsOf(String line) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String pair : line.split(" ")) {
            int equals = pair.indexOf('=');
            assertThat(equals).as("field %s in %s", pair, line).isPositive();
            assertThat(fields.put(pair.substring(0, equals), pair.substring(equals + 1)))
                    .as("repeated field in %s", line).isNull();
        }
        return fields;
    }

    /** Starts a second run of {@code workflowName} (run-2) and checks its lock instead. */
    private String startWatchedRun(String workflowName) {
        String newRunId = runService.startRun(workflowName, "r2").runId();
        appender.lock = (ReentrantLock) repository.findLock(newRunId).orElseThrow();
        return newRunId;
    }

    /** Records each line and whether the logging thread held the run's lock while writing it. */
    private static final class LockCheckingAppender extends AppenderBase<ILoggingEvent> {

        final List<String> lines = new ArrayList<>();
        final List<Boolean> heldLock = new ArrayList<>();
        ReentrantLock lock;

        @Override
        protected void append(ILoggingEvent event) {
            lines.add(event.getFormattedMessage());
            heldLock.add(lock.isHeldByCurrentThread());
        }
    }
}
