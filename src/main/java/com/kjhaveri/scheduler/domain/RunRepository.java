package com.kjhaveri.scheduler.domain;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;

/** Port for storing runs. Implementations must be thread-safe; the runs themselves are guarded by their lock (D-051). */
public interface RunRepository {

    /**
     * Returns the run already started for {@code (workflowName, requestId)}, or stores a new one.
     * Atomic per pair: simultaneous calls all get the same {@code runId}, and one of them created it (NFR-3).
     *
     * @param newRun called at most once, and only if the pair is new; must not call this repository
     * @return a {@code runId} that {@link #findById} already finds
     */
    CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun);

    /** The stored run itself, not a copy. Use it only under its lock. */
    Optional<Run> findById(String runId);

    /**
     * Every stored run id, finished runs included, as a new unmodifiable list in no particular order (D-063).
     * Weakly consistent: a run created during the call may be missing; a later call finds it.
     */
    List<String> runIds();

    /** The run's lock, created with the run (D-057). Never creates anything: empty for an unknown id. */
    Optional<Lock> findLock(String runId);

    /**
     * Stores the changes made to a run loaded from this repository; call it under the run's lock (D-051).
     *
     * @throws IllegalStateException if the run was not loaded from this repository
     */
    void save(Run run);

    /** @param created {@code false} if the run existed before this call */
    record CreateResult(String runId, boolean created) {
    }
}
