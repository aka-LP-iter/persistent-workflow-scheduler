package com.kjhaveri.scheduler.persistence;

import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Keeps runs in memory, each with its lock; they are lost on restart (D-002, D-057). Runs are kept by reference,
 * so a change is stored as soon as it is applied, and saving needs no copy (D-072).
 */
@Repository
public class InMemoryRunRepository implements RunRepository {

    private final ConcurrentMap<String, RunEntry> entriesById = new ConcurrentHashMap<>();
    private final ConcurrentMap<IdempotencyKey, String> runIdsByKey = new ConcurrentHashMap<>();

    @Override
    public CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun) {
        AtomicBoolean created = new AtomicBoolean();
        // Keep the callback short: while it runs, starts whose keys share a map bin wait for it.
        String runId = runIdsByKey.computeIfAbsent(new IdempotencyKey(workflowName, requestId), key -> {
            Run run = newRun.get();
            entriesById.put(run.runId(), new RunEntry(run, new ReentrantLock())); // before the key is published
            created.set(true);
            return run.runId();
        });
        return new CreateResult(runId, created.get());
    }

    @Override
    public boolean exists(String runId) {
        return entriesById.containsKey(runId);
    }

    @Override
    public List<String> runIds() {
        return List.copyOf(entriesById.keySet());
    }

    @Override
    public <T> Optional<T> read(String runId, LockMode mode, Function<Run, T> query) {
        return withLock(runId, mode, query);
    }

    @Override
    public <T> Optional<T> update(String runId, LockMode mode, Function<Run, T> change, Consumer<T> afterSave) {
        return withLock(runId, mode, run -> {
            T result = change.apply(run);
            // Stored already: the entry holds this very object.
            afterSave.accept(result);
            return result;
        });
    }

    /**
     * Not part of the port: lets tests hold a run's lock, to make the run busy, or check who holds it.
     * Never creates anything: empty for an unknown id.
     */
    public Optional<Lock> findLock(String runId) {
        return Optional.ofNullable(entriesById.get(runId)).map(RunEntry::lock);
    }

    private <T> Optional<T> withLock(String runId, LockMode mode, Function<Run, T> operation) {
        RunEntry entry = entriesById.get(runId);
        if (entry == null) {
            return Optional.empty();
        }
        Lock lock = entry.lock();
        if (mode == LockMode.WAIT) {
            lock.lock();
        } else if (!lock.tryLock()) {
            return Optional.empty();
        }
        try {
            return Optional.of(operation.apply(entry.run()));
        } finally {
            lock.unlock();
        }
    }

    private record RunEntry(Run run, Lock lock) {
    }

    private record IdempotencyKey(String workflowName, String requestId) {
    }
}
