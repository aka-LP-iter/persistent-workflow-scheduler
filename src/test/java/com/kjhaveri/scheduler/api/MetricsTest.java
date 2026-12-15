package com.kjhaveri.scheduler.api;

import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// T-108, D-071: counters are read from the MeterRegistry bean; /actuator/metrics is not exposed. Shared context, so the
// test compares counts before and after its own requests.
@SpringBootTest
@AutoConfigureMockMvc
class MetricsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MeterRegistry registry;

    @Test
    @DisplayName("T-108 a claim and a completion through the API increase scheduler.claims and scheduler.completions{result=success}")
    void countersIncrease() throws Exception {
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content("""
                {"workflowName": "t108", "steps": [{"stepId": "a", "priority": 1, "maxAttempts": 1}]}
                """)).andExpect(status().isCreated());
        String body = mockMvc.perform(post("/workflows/t108/runs").contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\": \"r1\"}")).andReturn().getResponse().getContentAsString();
        String runId = JsonPath.read(body, "$.runId");
        double claimsBefore = registry.counter("scheduler.claims").count();
        double successesBefore = registry.counter("scheduler.completions", "result", "success").count();

        mockMvc.perform(post("/runs/{runId}/claims", runId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\": \"w1\", \"maxCount\": 1}")).andExpect(status().isOk());
        mockMvc.perform(post("/runs/{runId}/steps/a/completions", runId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"success\"}")).andExpect(status().isOk());

        assertThat(registry.counter("scheduler.claims").count()).isEqualTo(claimsBefore + 1);
        assertThat(registry.counter("scheduler.completions", "result", "success").count()).isEqualTo(successesBefore + 1);
    }

    @Test
    @DisplayName("T-108 /actuator/metrics is not exposed (D-071)")
    void metricsEndpointNotExposed() throws Exception {
        mockMvc.perform(get("/actuator/metrics")).andExpect(status().isNotFound());
    }
}
