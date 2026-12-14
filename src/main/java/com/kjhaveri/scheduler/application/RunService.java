package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.IdRules;
import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import org.springframework.stereotype.Service;

import java.util.concurrent.locks.Lock;
import java.util.function.Function;

/** Starts runs and reads their summary. Every access to an existing run goes through its lock (D-003). */
@Service
public class RunService {

    private final WorkflowService workflowService;
    private final RunRepository repository;
    private final RunLocks locks;
    private final RunIdGenerator runIds;

    RunService(WorkflowService workflowService, RunRepository repository, RunLocks locks, RunIdGenerator runIds) {
        this.workflowService = workflowService;
        this.repository = repository;
        this.locks = locks;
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

    private Run newRun(String requestId, WorkflowDefinition definition) {
        String runId = runIds.next();
        locks.create(runId); // before the run becomes visible (D-044)
        return new Run(runId, requestId, definition);
    }

    /** Does not save, so it is for reading only (D-051). */
    private <T> T withRunLock(String runId, Function<Run, T> operation) {
        Lock lock = locks.find(runId).orElseThrow(RunService::runNotFound);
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
