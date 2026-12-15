package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.CompletionOutcome;
import com.kjhaveri.scheduler.domain.CompletionResult;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.ErrorCode;
import com.kjhaveri.scheduler.domain.IdRules;
import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunRepository.LockMode;
import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.RunSummary;
import com.kjhaveri.scheduler.domain.StepStatus;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Starts runs, claims and completes their steps, and reads their summary. Every access to an existing run goes through its lock (D-003). */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final WorkflowService workflowService;
    private final RunRepository repository;
    private final RunIdGenerator runIds;
    private final RunMetrics metrics;

    RunService(WorkflowService workflowService, RunRepository repository, RunIdGenerator runIds,
               MeterRegistry meterRegistry) {
        this.workflowService = workflowService;
        this.repository = repository;
        this.runIds = runIds;
        this.metrics = new RunMetrics(meterRegistry);
    }

    /** Idempotent by {@code (workflowName, requestId)} (D-006). The order of the checks is fixed by D-049. */
    public StartedRun startRun(String workflowName, String requestId) {
        WorkflowDefinition definition = workflowService.getWorkflow(workflowName);
        IdRules.checkRequestId(requestId);

        RunRepository.CreateResult result =
                repository.createIfAbsent(workflowName, requestId, () -> newRun(requestId, definition));
        // A repeated request can find a run that another thread is changing, so the status is read under the lock.
        RunStatus status = withRunLock(result.runId(), LockMode.WAIT, Run::status).orElseThrow();
        return new StartedRun(result.runId(), workflowName, status, result.created());
    }

    public RunSummary getSummary(String runId) {
        return withRunLock(runId, LockMode.WAIT, Run::summary).orElseThrow();
    }

    /**
     * The runs a claim would take a step from, for claims from any run (spec §2.8). Looks at every run, finished
     * ones included, and leaves out a run whose lock another thread holds, without waiting for it (NFR-2, D-063).
     * Reads only.
     *
     * @return in no particular order
     */
    public List<String> runsWithRunnableSteps() {
        List<String> runIds = new ArrayList<>();
        for (String runId : repository.runIds()) {
            if (withRunLock(runId, LockMode.SKIP, Run::hasRunnableSteps).orElse(false)) {
                runIds.add(runId);
            }
        }
        return runIds;
    }

    /**
     * Claims up to {@code maxCount} runnable steps of one run (spec §2.3). The order of the checks is fixed by D-059,
     * and they all run before the run lock is taken.
     *
     * @return in claim order; empty when nothing is runnable
     */
    public List<ClaimedStep> claim(String runId, String workerId, Integer maxCount) {
        if (!repository.exists(runId)) {
            throw runNotFound();
        }
        IdRules.checkWorkerId(workerId);
        Run.checkMaxCount(maxCount);

        List<ClaimedStep> claimed = changeRun(runId, LockMode.WAIT, run -> run.claim(workerId, maxCount),
                steps -> claimLogLines(runId, workerId, steps)).orElseThrow();
        metrics.claimed(claimed);
        return claimed;
    }

    /**
     * Claims like {@link #claim}, for claims from any run (spec §2.8), but never waits: a run whose lock another
     * thread holds gives {@code []} and is not changed (NFR-2, D-063). An unknown run also gives {@code []}.
     * The input is checked by {@link Run#claim}.
     *
     * @return in claim order; empty when nothing is runnable or the run is busy
     */
    public List<ClaimedStep> tryClaim(String runId, String workerId, int maxCount) {
        List<ClaimedStep> claimed = changeRun(runId, LockMode.SKIP, run -> run.claim(workerId, maxCount),
                steps -> claimLogLines(runId, workerId, steps)).orElse(List.of());
        metrics.claimed(claimed);
        return claimed;
    }

    private static List<String> claimLogLines(String runId, String workerId, List<ClaimedStep> claimed) {
        return claimed.stream()
                .map(step -> TransitionLog.stepTransition(runId, step.stepId(), workerId, step.attemptNumber(),
                        StepStatus.PENDING, StepStatus.IN_PROGRESS))
                .toList();
    }

    /**
     * Records the result of a claimed attempt (spec §2.4). The run is checked first, then the input, all before the
     * run lock is taken (D-017); the step checks run inside {@link Run#complete}. Logs the step's line, then one
     * line per step its final failure blocked, in walk order, with that step's own empty worker and attempt 0 (D-062).
     */
    public CompletionOutcome complete(String runId, String stepId, String workerId, Integer attemptNumber, String result) {
        if (!repository.exists(runId)) {
            throw runNotFound();
        }
        IdRules.checkWorkerId(workerId);
        Run.checkAttemptNumber(attemptNumber);
        CompletionResult parsed = CompletionResult.parse(result);

        CompletionOutcome outcome = changeRun(runId, LockMode.WAIT,
                run -> run.complete(stepId, workerId, attemptNumber, parsed),
                applied -> completionLogLines(runId, workerId, attemptNumber, applied)).orElseThrow();
        metrics.completed(parsed, outcome);
        return outcome;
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
     * The only way to change a run: the repository applies the change and saves the run under its lock (D-051).
     * Saves even if nothing changed. Then logs the change's transition lines, still under the lock, so a run's lines
     * are in the order its changes were applied (D-061). A rejected change saves and logs nothing.
     *
     * @return empty only under {@link LockMode#SKIP}, when the run is busy or unknown
     */
    private <T> Optional<T> changeRun(
            String runId, LockMode mode, Function<Run, T> change, Function<T, List<String>> logLines) {
        Optional<T> result = repository.update(runId, mode, change, applied -> {
            for (String line : logLines.apply(applied)) {
                log.info("{}", line);
            }
        });
        return orNotFound(result, mode);
    }

    /**
     * Saves nothing, so it is for reading only; changes go through {@link #changeRun} (D-051).
     * Under {@link LockMode#WAIT} an unknown run is {@code RUN_NOT_FOUND}; under {@link LockMode#SKIP} it, like a
     * run whose lock another thread holds, gives an empty result without waiting.
     *
     * @return empty only under {@link LockMode#SKIP}
     */
    private <T> Optional<T> withRunLock(String runId, LockMode mode, Function<Run, T> query) {
        return orNotFound(repository.read(runId, mode, query), mode);
    }

    /** Under WAIT the repository gives empty only for an unknown run. */
    private static <T> Optional<T> orNotFound(Optional<T> result, LockMode mode) {
        if (result.isEmpty() && mode == LockMode.WAIT) {
            throw runNotFound();
        }
        return result;
    }

    private static DomainException runNotFound() {
        // The id is unvalidated input, so the message does not repeat it (D-046).
        return new DomainException(ErrorCode.RUN_NOT_FOUND, "No run has this id");
    }
}
