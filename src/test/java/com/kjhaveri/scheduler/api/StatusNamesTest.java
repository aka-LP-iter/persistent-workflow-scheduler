package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.domain.RunStatus;
import com.kjhaveri.scheduler.domain.StepStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class StatusNamesTest {

    @Test
    @DisplayName("every RunStatus has its JSON name")
    void runStatusNames() {
        assertThat(Arrays.stream(RunStatus.values()).map(StatusNames::of))
                .containsExactly("running", "succeeded", "failed");
    }

    @Test
    @DisplayName("every StepStatus has its JSON name")
    void stepStatusNames() {
        assertThat(Arrays.stream(StepStatus.values()).map(StatusNames::of))
                .containsExactly("pending", "in_progress", "succeeded", "failed", "blocked");
    }
}
