package com.kjhaveri.scheduler.domain;

/** The result a worker reports for an attempt (spec §2.4). */
public enum CompletionResult {
    SUCCESS,
    FAIL;

    /**
     * Parses exactly {@code success} or {@code fail}: case matters, nothing is trimmed.
     *
     * @throws DomainException with {@link ErrorCode#INVALID_RESULT} otherwise, also when missing; the message
     *         does not repeat the value (D-046)
     */
    public static CompletionResult parse(String value) {
        if ("success".equals(value)) {
            return SUCCESS;
        }
        if ("fail".equals(value)) {
            return FAIL;
        }
        throw new DomainException(ErrorCode.INVALID_RESULT, "result must be success or fail");
    }
}
