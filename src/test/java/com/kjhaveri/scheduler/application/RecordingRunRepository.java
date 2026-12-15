package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;

import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;

/** Counts saves, and otherwise behaves like the real repository. */
final class RecordingRunRepository implements RunRepository {

    private final InMemoryRunRepository delegate = new InMemoryRunRepository();
    int saves;

    @Override
    public CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun) {
        return delegate.createIfAbsent(workflowName, requestId, newRun);
    }

    @Override
    public Optional<Run> findById(String runId) {
        return delegate.findById(runId);
    }

    @Override
    public Optional<Lock> findLock(String runId) {
        return delegate.findLock(runId);
    }

    @Override
    public void save(Run run) {
        saves++;
        delegate.save(run);
    }
}
