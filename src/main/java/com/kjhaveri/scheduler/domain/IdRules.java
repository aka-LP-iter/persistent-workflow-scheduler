package com.kjhaveri.scheduler.domain;

/** The blank and length rules for every id a client sends (D-039, D-045). Messages never repeat the value (D-046). */
public final class IdRules {

    static final int MAX_LENGTH = 128;

    private IdRules() {
    }

    /** @throws DomainException with {@link ErrorCode#REQUEST_ID_REQUIRED} or {@link ErrorCode#ID_TOO_LONG} */
    public static void checkRequestId(String requestId) {
        if (isMissing(requestId)) {
            throw new DomainException(ErrorCode.REQUEST_ID_REQUIRED, "requestId is required");
        }
        if (isTooLong(requestId)) {
            throw new DomainException(ErrorCode.ID_TOO_LONG,
                    "requestId can have at most " + MAX_LENGTH + " characters");
        }
    }

    /** @throws DomainException with {@link ErrorCode#WORKER_ID_REQUIRED} or {@link ErrorCode#ID_TOO_LONG} */
    public static void checkWorkerId(String workerId) {
        if (isMissing(workerId)) {
            throw new DomainException(ErrorCode.WORKER_ID_REQUIRED, "workerId is required");
        }
        if (isTooLong(workerId)) {
            throw new DomainException(ErrorCode.ID_TOO_LONG,
                    "workerId can have at most " + MAX_LENGTH + " characters");
        }
    }

    static boolean isMissing(String value) {
        return value == null || value.isBlank();
    }

    static boolean isTooLong(String value) {
        return value.length() > MAX_LENGTH;
    }
}
