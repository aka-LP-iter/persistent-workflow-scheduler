package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.IdRules;
import com.kjhaveri.scheduler.domain.Run;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Claims from any run (spec §2.8, D-058): ready runs take turns, one step per turn, least recently served first
 * (R-8). Owns the turn order and uses runs only through {@link RunService} (D-056). Takes no lock of its own:
 * turn order holds between claims that do not overlap (D-065).
 */
@Service
public class DispatchService {

    /** Least recently served first, a never-served run counting as 0; ties by {@code runId} as text (D-064). */
    private static final Comparator<Turn> TURN_ORDER =
            Comparator.comparingLong(Turn::lastServed).thenComparing(Turn::runId);

    private final RunService runService;
    /** runId → the counter value of its latest turn. */
    private final ConcurrentMap<String, Long> lastServed = new ConcurrentHashMap<>();
    private final AtomicLong turnCounter = new AtomicLong();

    DispatchService(RunService runService) {
        this.runService = runService;
    }

    /**
     * Claims up to {@code maxCount} runnable steps from any runs, in passes over the ready runs in turn order. A run
     * that is busy, or gives nothing, is passed over and left out of later passes. The input is checked as in
     * spec §2.3 without the run check, before any lock is taken.
     *
     * @return unmodifiable, in the order claimed; empty when no run has a runnable step
     */
    public List<DispatchedStep> claim(String workerId, Integer maxCount) {
        IdRules.checkWorkerId(workerId);
        Run.checkMaxCount(maxCount);

        List<String> turnOrder = turnOrder(runService.runsWithRunnableSteps());
        List<DispatchedStep> claimed = new ArrayList<>();
        while (claimed.size() < maxCount && !turnOrder.isEmpty()) {
            List<String> gaveStep = new ArrayList<>();
            for (String runId : turnOrder) {
                if (claimed.size() == maxCount) {
                    break;
                }
                List<ClaimedStep> step = runService.tryClaim(runId, workerId, 1);
                if (!step.isEmpty()) {
                    // Written after tryClaim returned, so outside the run lock (design §4).
                    lastServed.put(runId, turnCounter.incrementAndGet());
                    claimed.add(DispatchedStep.of(runId, step.get(0)));
                    gaveStep.add(runId);
                }
            }
            turnOrder = gaveStep;
        }
        return Collections.unmodifiableList(claimed);
    }

    /** Reads each run's {@code lastServed} once, so other claims changing it cannot disturb the sort. */
    private List<String> turnOrder(List<String> runIds) {
        return runIds.stream()
                .map(runId -> new Turn(runId, lastServed.getOrDefault(runId, 0L)))
                .sorted(TURN_ORDER)
                .map(Turn::runId)
                .toList();
    }

    private record Turn(String runId, long lastServed) {
    }
}
