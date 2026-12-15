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
import java.util.function.Supplier;

/** Keeps runs in memory, each with its lock; they are lost on restart (D-002, D-057). */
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
    public Optional<Run> findById(String runId) {
        return Optional.ofNullable(entriesById.get(runId)).map(RunEntry::run);
    }

    @Override
    public List<String> runIds() {
        return List.copyOf(entriesById.keySet());
    }

    @Override
    public Optional<Lock> findLock(String runId) {
        return Optional.ofNullable(entriesById.get(runId)).map(RunEntry::lock);
    }

    /** Runs are stored by reference, so the changes are already here; this only checks the caller's run is ours. */
    @Override
    public void save(Run run) {
        RunEntry entry = entriesById.get(run.runId());
        if (entry == null || entry.run() != run) {
            throw new IllegalStateException("Only a run loaded from this repository can be saved");
        }
    }

    private record RunEntry(Run run, Lock lock) {
    }

    private record IdempotencyKey(String workflowName, String requestId) {
    }
}
