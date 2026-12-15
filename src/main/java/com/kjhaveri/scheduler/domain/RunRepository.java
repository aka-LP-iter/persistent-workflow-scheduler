package com.kjhaveri.scheduler.domain;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Port for storing runs. Implementations must be thread-safe.
 * A run is reached only through {@link #read} and {@link #update}, which hold the run's lock for the whole call, so
 * the locking stays inside the adapter (D-072): a {@code ReentrantLock} in memory, a transaction with
 * {@code SELECT … FOR UPDATE} (or {@code SKIP LOCKED}) in a database, with {@link Run#restore} on load and
 * {@link Run#snapshot} on save.
 */
public interface RunRepository {

    /** Whether {@link #read} and {@link #update} wait for a run another caller holds, or skip it (D-063). */
    enum LockMode { WAIT, SKIP }

    /**
     * Returns the run already started for {@code (workflowName, requestId)}, or stores a new one.
     * Atomic per pair: simultaneous calls all get the same {@code runId}, and one of them created it (NFR-3).
     *
     * @param newRun called at most once, and only if the pair is new; must not call this repository
     * @return a {@code runId} that {@link #exists} already finds
     */
    CreateResult createIfAbsent(String workflowName, String requestId, Supplier<Run> newRun);

    /** Never creates anything (D-057). Runs are never removed, so once true it stays true. */
    boolean exists(String runId);

    /**
     * Every stored run id, finished runs included, as a new unmodifiable list in no particular order (D-063).
     * Weakly consistent: a run created during the call may be missing; a later call finds it.
     */
    List<String> runIds();

    /**
     * Applies {@code query} to the run under its lock, and stores nothing. {@code query} must not change the run.
     *
     * @return empty if the run is unknown, or, under {@link LockMode#SKIP}, if another caller holds it
     */
    <T> Optional<T> read(String runId, LockMode mode, Function<Run, T> query);

    /**
     * Applies {@code change} to the run under its lock, stores the run, then calls {@code afterSave} with the
     * result, still under the lock, so callers can record changes in the order they were applied (D-061).
     * If {@code change} throws, nothing is stored and {@code afterSave} is not called; the domain methods change
     * nothing when they throw (state-machine §5). A database adapter calls {@code afterSave} before it commits, so
     * a failed commit leaves {@code afterSave}'s effects for a change that was not stored (design §8.1).
     *
     * @return empty if the run is unknown, or, under {@link LockMode#SKIP}, if another caller holds it
     */
    <T> Optional<T> update(String runId, LockMode mode, Function<Run, T> change, Consumer<T> afterSave);

    /** @param created {@code false} if the run existed before this call */
    record CreateResult(String runId, boolean created) {
    }
}
