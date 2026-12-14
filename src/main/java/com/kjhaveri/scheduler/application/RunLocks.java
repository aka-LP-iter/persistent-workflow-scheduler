package com.kjhaveri.scheduler.application;

import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** One lock per run (D-003). */
@Component
class RunLocks {

    private final ConcurrentMap<String, Lock> locksByRunId = new ConcurrentHashMap<>();

    /** Called once per run, before the run becomes visible (D-044). */
    void create(String runId) {
        locksByRunId.put(runId, new ReentrantLock());
    }

    /** Never creates a lock, so unknown run ids use no memory (D-044). */
    Optional<Lock> find(String runId) {
        return Optional.ofNullable(locksByRunId.get(runId));
    }
}
