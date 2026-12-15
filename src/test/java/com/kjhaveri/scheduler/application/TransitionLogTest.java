package com.kjhaveri.scheduler.application;

import com.kjhaveri.scheduler.domain.StepStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// Supports NFR-14 and D-045. The captured-log test T-106 is in slice 06.
class TransitionLogTest {

    @Test
    @DisplayName("NFR-14 a step_transition line has its six fields in design §7's order, statuses in lower case")
    void fieldsInOrder() {
        String line = TransitionLog.stepTransition(
                "run-1", "load-model", "worker-a", 1, StepStatus.PENDING, StepStatus.IN_PROGRESS);

        assertThat(line).isEqualTo("event=step_transition runId=run-1 stepId=load-model workerId=worker-a"
                + " attemptNumber=1 from=pending to=in_progress");
    }

    @Test
    @DisplayName("D-062 a pending → blocked line for a never-claimed step has an empty workerId and attemptNumber 0")
    void blockedStepLine() {
        String line = TransitionLog.stepTransition("run-1", "b", null, 0, StepStatus.PENDING, StepStatus.BLOCKED);

        assertThat(line).isEqualTo(
                "event=step_transition runId=run-1 stepId=b workerId= attemptNumber=0 from=pending to=blocked");
    }

    @Test
    @DisplayName("D-045 line breaks and other control characters in a workerId are escaped, so the line stays one line")
    void controlCharactersEscaped() {
        String line = TransitionLog.stepTransition(
                "run-1", "a", "evil\nevent=fake\r\u0007", 2, StepStatus.PENDING, StepStatus.IN_PROGRESS);

        assertThat(line).doesNotContain("\n", "\r", "\u0007");
        assertThat(line).contains("workerId=evil\\nevent=fake\\r\\u0007 attemptNumber=2");
    }

    @Test
    @DisplayName("D-045 a backslash is doubled, so a literal backslash-n cannot pass for an escaped line break")
    void backslashEscaped() {
        String line = TransitionLog.stepTransition(
                "run-1", "a", "w\\n", 1, StepStatus.PENDING, StepStatus.IN_PROGRESS);

        assertThat(line).contains("workerId=w\\\\n ");
    }

    @Test
    @DisplayName("D-045 runId and stepId are escaped too")
    void allClientValuesEscaped() {
        String line = TransitionLog.stepTransition(
                "run\n1", "step\t1", "w", 1, StepStatus.PENDING, StepStatus.IN_PROGRESS);

        assertThat(line).contains("runId=run\\n1 stepId=step\\u0009" + "1 ");
    }
}
