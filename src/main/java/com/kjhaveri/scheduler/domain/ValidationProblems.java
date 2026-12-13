package com.kjhaveri.scheduler.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects the problems found in one draft, in the order they are added.
 * Keeps the first {@value #MAX_REPORTED} and only counts the rest, so a response stays small (D-040).
 */
final class ValidationProblems {

    private static final int MAX_REPORTED = 100;

    private final List<ErrorDetail> reported = new ArrayList<>();
    private int total;

    void add(DetailCode code, String message, String field) {
        total++;
        if (reported.size() < MAX_REPORTED) {
            reported.add(new ErrorDetail(code, message, field));
        }
    }

    boolean isEmpty() {
        return total == 0;
    }

    DomainException toException() {
        String message = "Workflow definition has " + total + (total == 1 ? " problem" : " problems");
        if (total > MAX_REPORTED) {
            message += "; the first " + MAX_REPORTED + " are listed";
        }
        return new DomainException(ErrorCode.INVALID_WORKFLOW_DEFINITION, message, reported);
    }
}
