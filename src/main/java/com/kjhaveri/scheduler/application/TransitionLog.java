package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.StepStatus;

import java.util.Locale;

/**
 * Builds the {@code step_transition} log line (NFR-14, design §7). Line breaks and other control characters
 * in client values are escaped, so one transition is always one line and a value cannot fake another line (D-045).
 * Spaces and {@code =} are not escaped, so a value such as {@code w from=failed} can still look like an extra field.
 */
final class TransitionLog {

    private TransitionLog() {
    }

    /** A {@code null} workerId, for a step blocked by T5 that was never claimed, is written empty (D-062). */
    static String stepTransition(
            String runId, String stepId, String workerId, int attemptNumber, StepStatus from, StepStatus to) {
        return "event=step_transition"
                + " runId=" + escape(runId)
                + " stepId=" + escape(stepId)
                + " workerId=" + (workerId == null ? "" : escape(workerId))
                + " attemptNumber=" + attemptNumber
                + " from=" + nameOf(from)
                + " to=" + nameOf(to);
    }

    /** {@code \} → {@code \\}, line feed → {@code \n}, carriage return → {@code \r}, other control characters → {@code \}{@code uXXXX}. */
    static String escape(String value) {
        StringBuilder escaped = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                default -> {
                    if (Character.isISOControl(c)) {
                        escaped.append(String.format("\\u%04x", (int) c));
                    } else {
                        escaped.append(c);
                    }
                }
            }
        }
        return escaped.toString();
    }

    /** The same lower-case names as the API, such as {@code in_progress}. */
    private static String nameOf(StepStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }
}
