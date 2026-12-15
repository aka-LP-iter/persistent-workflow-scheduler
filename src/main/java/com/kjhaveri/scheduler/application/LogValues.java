package com.kjhaveri.scheduler.application;

/**
 * Makes a client value safe to put in a log line (D-045): line breaks and other control characters are escaped, so
 * one event is always one line and a value cannot fake another line. Spaces and {@code =} are not escaped. Used by
 * the transition log and by the API's {@code unexpected_error} line (D-068).
 */
public final class LogValues {

    private LogValues() {
    }

    /** {@code \} → {@code \\}, line feed → {@code \n}, carriage return → {@code \r}, other control characters → {@code \}{@code uXXXX}. */
    public static String escape(String value) {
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
}
