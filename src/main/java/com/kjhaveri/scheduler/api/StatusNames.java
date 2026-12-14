package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.StepStatus;

import java.util.Locale;

/** The JSON names of statuses, such as {@code in_progress}. Kept here because domain has no JSON annotations. */
final class StatusNames {

    private StatusNames() {
    }

    static String of(RunStatus status) {
        return jsonName(status);
    }

    static String of(StepStatus status) {
        return jsonName(status);
    }

    private static String jsonName(Enum<?> status) {
        return status.name().toLowerCase(Locale.ROOT);
    }
}
