package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.RunSnapshot;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A store shaped like a database adapter (D-072, design §8.1): it keeps only each run's {@link RunSnapshot}, never
 * the {@link Run} object, so every call loads a new run with {@link Run#restore} and every update writes
 * {@link Run#snapshot} back. The lock map stands in for the row lock. Test code only.
 */
final class SnapshotRunRepository implements RunRepository {

    private final ConcurrentMap<String, RunSnapshot> rowsById = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Lock> locksById = new ConcurrentHashMap<>();
    /** Stands in for the unique constraint on {@code (workflow_name, request_id)}. */
    private final ConcurrentMap<List<String>, String> runIdsByKey = new ConcurrentHashMap<>();

    @Override
    public CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun) {
        boolean[] created = {false};
        String runId = runIdsByKey.computeIfAbsent(List.of(workflowName, requestId), key -> {
            RunSnapshot row = newRun.get().snapshot();
            // Lock first: a run is found by its row, so once the row is there its lock is too.
            locksById.put(row.runId(), new ReentrantLock());
            rowsById.put(row.runId(), row);
            created[0] = true;
            return row.runId();
        });
        return new CreateResult(runId, created[0]);
    }

    @Override
    public boolean exists(String runId) {
        return rowsById.containsKey(runId);
    }

    @Override
    public List<String> runIds() {
        return List.copyOf(rowsById.keySet());
    }

    @Override
    public <T> Optional<T> read(String runId, LockMode mode, Function<Run, T> query) {
        return inTransaction(runId, mode, query);
    }

    @Override
    public <T> Optional<T> update(String runId, LockMode mode, Function<Run, T> change, Consumer<T> afterSave) {
        return inTransaction(runId, mode, run -> {
            T result = change.apply(run);
            rowsById.put(runId, run.snapshot());
            afterSave.accept(result);
            return result;
        });
    }

    /** Lock the row, load it into a new {@link Run}, apply, unlock. */
    private <T> Optional<T> inTransaction(String runId, LockMode mode, Function<Run, T> work) {
        if (!rowsById.containsKey(runId)) {
            return Optional.empty();
        }
        Lock lock = locksById.get(runId);
        if (mode == LockMode.WAIT) {
            lock.lock();
        } else if (!lock.tryLock()) {
            return Optional.empty();
        }
        try {
            return Optional.of(work.apply(Run.restore(rowsById.get(runId))));
        } finally {
            lock.unlock();
        }
    }
}
