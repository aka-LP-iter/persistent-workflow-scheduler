package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.CompletionOutcome;
import com.kjhaveri.scheduler.domain.CompletionResult;
import com.kjhaveri.scheduler.domain.StepStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import java.util.List;

/**
 * The counters of design §7 (NFR-16, D-071), recorded by {@link RunService} after a change is applied, so a rejected
 * change counts nothing. Counters are thread-safe and need no order, so they are recorded outside the run lock.
 */
final class RunMetrics {

    private final Counter claims;
    private final Counter successes;
    private final Counter fails;
    private final Counter retries;
    private final Counter failedSteps;
    private final Counter blockedSteps;

    RunMetrics(MeterRegistry registry) {
        claims = Counter.builder("scheduler.claims")
                .description("Steps claimed (T1), not claim requests")
                .register(registry);
        successes = completions(registry, "success");
        fails = completions(registry, "fail");
        retries = Counter.builder("scheduler.retries")
                .description("Failed attempts with attempts left, back to pending (T3)")
                .register(registry);
        failedSteps = Counter.builder("scheduler.steps.failed")
                .description("Steps failed for good (T4)")
                .register(registry);
        blockedSteps = Counter.builder("scheduler.steps.blocked")
                .description("Steps blocked by a failed dependency (T5), one per step")
                .register(registry);
    }

    private static Counter completions(MeterRegistry registry, String result) {
        return Counter.builder("scheduler.completions")
                .description("Accepted completions, by result")
                .tag("result", result)
                .register(registry);
    }

    void claimed(List<ClaimedStep> claimed) {
        claims.increment(claimed.size());
    }

    void completed(CompletionResult result, CompletionOutcome outcome) {
        if (result == CompletionResult.SUCCESS) {
            successes.increment();
            return;
        }
        fails.increment();
        if (outcome.stepStatus() == StepStatus.PENDING) {
            retries.increment();
        } else {
            failedSteps.increment();
            blockedSteps.increment(outcome.blockedStepIds().size());
        }
    }
}
