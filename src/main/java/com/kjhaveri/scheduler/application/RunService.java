package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.CompletionOutcome;
import com.kjhaveri.scheduler.domain.CompletionResult;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.IdRules;
import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.StepStatus;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;

/** Starts runs, claims and completes their steps, and reads their summary. Every access to an existing run goes through its lock (D-003). */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final WorkflowService workflowService;
    private final RunRepository repository;
    private final RunIdGenerator runIds;

    RunService(WorkflowService workflowService, RunRepository repository, RunIdGenerator runIds) {
        this.workflowService = workflowService;
        this.repository = repository;
        this.runIds = runIds;
    }

    /** Idempotent by {@code (workflowName, requestId)} (D-006). The order of the checks is fixed by D-049. */
    public StartedRun startRun(String workflowName, String requestId) {
        WorkflowDefinition definition = workflowService.getWorkflow(workflowName);
        IdRules.checkRequestId(requestId);

        RunRepository.CreateResult result =
                repository.createIfAbsent(workflowName, requestId, () -> newRun(requestId, definition));
        // A repeated request can find a run that another thread is changing, so the status is read under the lock.
        RunStatus status = withRunLock(result.runId(), Run::status);
        return new StartedRun(result.runId(), workflowName, status, result.created());
    }

    public RunSummary getSummary(String runId) {
        return withRunLock(runId, Run::summary);
    }

    /**
     * Claims up to {@code maxCount} runnable steps of one run (spec §2.3). The order of the checks is fixed by D-059,
     * and they all run before the run lock is taken.
     *
     * @return in claim order; empty when nothing is runnable
     */
    public List<ClaimedStep> claim(String runId, String workerId, Integer maxCount) {
        if (repository.findLock(runId).isEmpty()) {
            throw runNotFound();
        }
        IdRules.checkWorkerId(workerId);
        Run.checkMaxCount(maxCount);

        return changeRun(runId, run -> run.claim(workerId, maxCount), claimed -> claimed.stream()
                .map(step -> TransitionLog.stepTransition(runId, step.stepId(), workerId, step.attemptNumber(),
                        StepStatus.PENDING, StepStatus.IN_PROGRESS))
                .toList());
    }

    /**
     * Records the result of a claimed attempt (spec §2.4). The run is checked first, then the input, all before the
     * run lock is taken (D-017); the step checks run inside {@link Run#complete}. Logs the step's line, then one
     * line per step its final failure blocked, in walk order, with that step's own empty worker and attempt 0 (D-062).
     */
    public CompletionOutcome complete(String runId, String stepId, String workerId, Integer attemptNumber, String result) {
        if (repository.findLock(runId).isEmpty()) {
            throw runNotFound();
        }
        IdRules.checkWorkerId(workerId);
        Run.checkAttemptNumber(attemptNumber);
        CompletionResult parsed = CompletionResult.parse(result);

        return changeRun(runId, run -> run.complete(stepId, workerId, attemptNumber, parsed),
                outcome -> completionLogLines(runId, workerId, attemptNumber, outcome));
    }

    private static List<String> completionLogLines(
            String runId, String workerId, int attemptNumber, CompletionOutcome outcome) {
        List<String> lines = new ArrayList<>();
        lines.add(TransitionLog.stepTransition(runId, outcome.stepId(), workerId, attemptNumber,
                StepStatus.IN_PROGRESS, outcome.stepStatus()));
        for (String blockedStepId : outcome.blockedStepIds()) {
            lines.add(TransitionLog.stepTransition(runId, blockedStepId, null, 0,
                    StepStatus.PENDING, StepStatus.BLOCKED));
        }
        return lines;
    }

    private Run newRun(String requestId, WorkflowDefinition definition) {
        return new Run(runIds.next(), requestId, definition);
    }

    /**
     * The only way to change a run: load, change and save under its lock (D-051). Saves even if nothing changed.
     * Then logs the change's transition lines, still under the lock, so a run's lines are in the order its
     * changes were applied (D-061). A rejected change saves and logs nothing.
     */
    private <T> T changeRun(String runId, Function<Run, T> change, Function<T, List<String>> logLines) {
        return withRunLock(runId, run -> {
            T result = change.apply(run);
            repository.save(run);
            for (String line : logLines.apply(result)) {
                log.info("{}", line);
            }
            return result;
        });
    }

    /** Does not save, so it is for reading only; changes go through {@link #changeRun} (D-051). */
    private <T> T withRunLock(String runId, Function<Run, T> operation) {
        Lock lock = repository.findLock(runId).orElseThrow(RunService::runNotFound);
        lock.lock();
        try {
            return operation.apply(repository.findById(runId).orElseThrow(RunService::runNotFound));
        } finally {
            lock.unlock();
        }
    }

    private static DomainException runNotFound() {
        // The id is unvalidated input, so the message does not repeat it (D-046).
        return new DomainException(ErrorCode.RUN_NOT_FOUND, "No run has this id");
    }
}
