package com.kjhaveri.scheduler.persistence;

import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.RunRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Keeps runs in memory; they are lost on restart (D-002). */
@Repository
public class InMemoryRunRepository implements RunRepository {

    private final ConcurrentMap<String, Run> runsById = new ConcurrentHashMap<>();
    private final ConcurrentMap<IdempotencyKey, String> runIdsByKey = new ConcurrentHashMap<>();

    @Override
    public CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun) {
        AtomicBoolean created = new AtomicBoolean();
        // Keep the callback short: while it runs, starts whose keys share a map bin wait for it.
        String runId = runIdsByKey.computeIfAbsent(new IdempotencyKey(workflowName, requestId), key -> {
            Run run = newRun.get();
            runsById.put(run.runId(), run); // before the key is published
            created.set(true);
            return run.runId();
        });
        return new CreateResult(runId, created.get());
    }

    @Override
    public Optional<Run> findById(String runId) {
        return Optional.ofNullable(runsById.get(runId));
    }

    private record IdempotencyKey(String workflowName, String requestId) {
    }
}
