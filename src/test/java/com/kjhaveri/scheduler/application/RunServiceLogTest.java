package com.kjhaveri.scheduler.application;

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
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

// T-76, D-061: each transition is logged once, under the run's lock, before the call returns.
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
        runService = new RunService(workflowService, repository, new RunIdGenerator());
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
