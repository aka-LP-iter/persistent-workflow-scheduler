package com.kjhaveri.scheduler.domain;

import java.util.ArrayList;
import java.util.List;

/** Collects the problems found in one draft, in the order they are added. */
final class ValidationProblems {

    private final List<ErrorDetail> details = new ArrayList<>();

    void add(DetailCode code, String message, String field) {
        details.add(new ErrorDetail(code, message, field));
    }

    boolean isEmpty() {
        return details.isEmpty();
    }

    DomainException toException() {
        int total = details.size();
        String message = "Workflow definition has " + total + (total == 1 ? " problem" : " problems");
        return new DomainException(ErrorCode.INVALID_WORKFLOW_DEFINITION, message, details);
    }
}
