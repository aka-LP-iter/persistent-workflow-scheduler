package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.persistence.InMemoryRunRepository;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Counts saves (updates whose change was applied and stored), and otherwise behaves like the real repository. */
final class RecordingRunRepository implements RunRepository {

    private final InMemoryRunRepository delegate = new InMemoryRunRepository();
    int saves;

    @Override
    public CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun) {
        return delegate.createIfAbsent(workflowName, requestId, newRun);
    }

    @Override
    public boolean exists(String runId) {
        return delegate.exists(runId);
    }

    @Override
    public List<String> runIds() {
        return delegate.runIds();
    }

    @Override
    public <T> Optional<T> read(String runId, LockMode mode, Function<Run, T> query) {
        return delegate.read(runId, mode, query);
    }

    @Override
    public <T> Optional<T> update(String runId, LockMode mode, Function<Run, T> change, Consumer<T> afterSave) {
        return delegate.update(runId, mode, change, result -> {
            saves++;
            afterSave.accept(result);
        });
    }

    /** See {@link InMemoryRunRepository#findLock}. */
    Optional<Lock> findLock(String runId) {
        return delegate.findLock(runId);
    }
}
