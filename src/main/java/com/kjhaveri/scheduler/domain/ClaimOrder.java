package com.kjhaveri.scheduler.domain;

import java.util.Comparator;

/**
 * The claim order rule, and its only home: priority descending, then {@code stepId} ascending by
 * {@link String#compareTo} (R-3, D-054). Step ids are unique within a run, so two steps of one run never compare equal.
 */
public final class ClaimOrder implements Comparator<StepDefinition> {

    public static final ClaimOrder INSTANCE = new ClaimOrder();

    private ClaimOrder() {
    }

    @Override
    public int compare(StepDefinition first, StepDefinition second) {
        int byPriority = Integer.compare(second.priority(), first.priority());
        return byPriority != 0 ? byPriority : first.stepId().compareTo(second.stepId());
    }
}
