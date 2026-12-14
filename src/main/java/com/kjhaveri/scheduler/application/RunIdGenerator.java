package com.kjhaveri.scheduler.application;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/** Hands out {@code run-1}, {@code run-2}, ... (D-015). A database sequence would replace it. */
@Component
class RunIdGenerator {

    private final AtomicLong lastNumber = new AtomicLong();

    String next() {
        return "run-" + lastNumber.incrementAndGet();
    }
}
