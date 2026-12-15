package com.kjhaveri.scheduler.application;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;

/** Holds a run's lock on a helper thread until closed, so the test thread sees the run as busy. */
final class RunLockHolder implements AutoCloseable {

    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Future<?> holding;

    /** Returns once the helper thread holds the lock. */
    RunLockHolder(Lock lock) throws InterruptedException {
        CountDownLatch held = new CountDownLatch(1);
        holding = executor.submit(() -> {
            lock.lock();
            try {
                held.countDown();
                release.await(30, TimeUnit.SECONDS);
            } finally {
                lock.unlock();
            }
            return null;
        });
        if (!held.await(10, TimeUnit.SECONDS)) {
            close();
            throw new IllegalStateException("The helper thread did not take the lock");
        }
    }

    /** Releases the lock and waits until the helper thread has let it go. */
    @Override
    public void close() {
        release.countDown();
        try {
            holding.get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("The helper thread did not release the lock", e);
        } finally {
            executor.shutdownNow();
        }
    }
}
