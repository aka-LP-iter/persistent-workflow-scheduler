package com.kjhaveri.scheduler.api;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Full context, because @WebMvcTest skips JacksonConfig. Test classes share the context and its storage,
// so every test uses its own workflow name and none expects a fixed run id.
@SpringBootTest
@AutoConfigureMockMvc
class ClaimApiTest {

    private static final String UNKNOWN_RUN = "run-does-not-exist";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("a claim returns 200 with the claimed steps in claim order, each with attemptNumber 1")
    void successfulClaim() throws Exception {
        String runId = startRun("claim-ok");

        claim(runId, """
                {"workerId": "worker-a", "maxCount": 5}
                """)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"stepId": "validate", "attemptNumber": 1},
                         {"stepId": "load-model", "attemptNumber": 1}]
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("a claim with nothing runnable returns 200 []")
    void nothingRunnable() throws Exception {
        String runId = startRun("claim-empty");
        claim(runId, "{\"workerId\": \"w1\", \"maxCount\": 5}").andExpect(status().isOk());

        claim(runId, "{\"workerId\": \"w1\", \"maxCount\": 5}")
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-46 a missing maxCount is 400 INVALID_MAX_COUNT")
    void missingMaxCount() throws Exception {
        String runId = startRun("t46-missing");

        claim(runId, "{\"workerId\": \"w1\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MAX_COUNT"))
                .andExpect(jsonPath("$.message").value("maxCount must be at least 1"));
    }

    @ParameterizedTest(name = "T-46 maxCount {0} is 400 INVALID_MAX_COUNT")
    @ValueSource(strings = {"0", "-1", "null"})
    void invalidMaxCount(String maxCount) throws Exception {
        String runId = startRun("t46-" + maxCount);

        claim(runId, "{\"workerId\": \"w1\", \"maxCount\": %s}".formatted(maxCount))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MAX_COUNT"));
    }

    @ParameterizedTest(name = "T-47 workerId {0} is 400 WORKER_ID_REQUIRED")
    @ValueSource(strings = {"\"\"", "\"   \"", "null"})
    void blankWorkerId(String workerId) throws Exception {
        String runId = startRun("t47-blank-" + workerId.length());

        claim(runId, "{\"workerId\": %s, \"maxCount\": 1}".formatted(workerId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WORKER_ID_REQUIRED"))
                .andExpect(jsonPath("$.message").value("workerId is required"));
    }

    @Test
    @DisplayName("T-47 a missing workerId is 400 WORKER_ID_REQUIRED")
    void missingWorkerId() throws Exception {
        String runId = startRun("t47-missing");

        claim(runId, "{\"maxCount\": 1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WORKER_ID_REQUIRED"));
    }

    @Test
    @DisplayName("T-47 a workerId of 129 characters is 400 ID_TOO_LONG")
    void tooLongWorkerId() throws Exception {
        String runId = startRun("t47-long");

        claim(runId, "{\"workerId\": \"%s\", \"maxCount\": 1}".formatted("w".repeat(129)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ID_TOO_LONG"))
                .andExpect(jsonPath("$.message").value("workerId can have at most 128 characters"));
    }

    @Test
    @DisplayName("T-47 D-059 a blank workerId with maxCount 0 is 400 WORKER_ID_REQUIRED")
    void workerIdCheckedBeforeMaxCount() throws Exception {
        String runId = startRun("t47-order");

        claim(runId, "{\"workerId\": \" \", \"maxCount\": 0}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WORKER_ID_REQUIRED"));
    }

    @Test
    @DisplayName("T-48 an unknown run is 404 RUN_NOT_FOUND")
    void unknownRun() throws Exception {
        claim(UNKNOWN_RUN, "{\"workerId\": \"w1\", \"maxCount\": 1}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RUN_NOT_FOUND"));
    }

    @Test
    @DisplayName("T-48 D-059 an unknown run with a blank workerId and maxCount 0 is still 404 RUN_NOT_FOUND")
    void runCheckedFirst() throws Exception {
        claim(UNKNOWN_RUN, "{\"workerId\": \" \", \"maxCount\": 0}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RUN_NOT_FOUND"));
    }

    @Test
    @DisplayName("T-51 the exercise's body with runId in it claims the same steps as the body without it")
    void runIdInBodyIsIgnored() throws Exception {
        registerWorkflow("t51");
        String withRunIdInBody = startRun("t51", "r1");
        String withoutRunIdInBody = startRun("t51", "r2");

        String expected = claim(withoutRunIdInBody, "{\"workerId\": \"worker-a\", \"maxCount\": 1}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        claim(withRunIdInBody, """
                {"runId": "%s", "workerId": "worker-a", "maxCount": 1}
                """.formatted(UNKNOWN_RUN))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("D-030 maxCount sent as a string is 400 MALFORMED_REQUEST")
    void maxCountAsString() throws Exception {
        String runId = startRun("claim-string");

        claim(runId, "{\"workerId\": \"w1\", \"maxCount\": \"2\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    @DisplayName("T-87 a claim on a succeeded run returns 200 []")
    void claimOnSucceededRun() throws Exception {
        String runId = startSingleStepRun("t87-ok");
        claim(runId, "{\"workerId\": \"w1\", \"maxCount\": 1}").andExpect(status().isOk());
        complete(runId, "success").andExpect(jsonPath("$.runStatus").value("succeeded"));

        claim(runId, "{\"workerId\": \"w1\", \"maxCount\": 5}")
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-87 a claim on a failed run returns 200 []")
    void claimOnFailedRun() throws Exception {
        String runId = startSingleStepRun("t87-fail");
        claim(runId, "{\"workerId\": \"w1\", \"maxCount\": 1}").andExpect(status().isOk());
        complete(runId, "fail").andExpect(jsonPath("$.runStatus").value("failed"));

        claim(runId, "{\"workerId\": \"w2\", \"maxCount\": 5}")
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    /** One step "only", one attempt. */
    private String startSingleStepRun(String workflowName) throws Exception {
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content("""
                        {"workflowName": "%s", "steps": [{"stepId": "only", "priority": 1, "maxAttempts": 1}]}
                        """.formatted(workflowName)))
                .andExpect(status().isCreated());
        return startRun(workflowName, "r1");
    }

    /** Completes attempt 1 of "only" as w1. */
    private ResultActions complete(String runId, String result) throws Exception {
        return mockMvc.perform(post("/runs/{runId}/steps/{stepId}/completions", runId, "only")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"%s\"}"
                                .formatted(result)))
                .andExpect(status().isOk());
    }

    private String startRun(String workflowName) throws Exception {
        registerWorkflow(workflowName);
        return startRun(workflowName, "r1");
    }

    private void registerWorkflow(String workflowName) throws Exception {
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content("""
                        {"workflowName": "%s", "steps": [
                          {"stepId": "load-model", "priority": 1, "maxAttempts": 2},
                          {"stepId": "validate", "priority": 5, "maxAttempts": 2},
                          {"stepId": "publish", "priority": 9, "maxAttempts": 2,
                           "dependencies": ["load-model", "validate"]}
                        ]}
                        """.formatted(workflowName)))
                .andExpect(status().isCreated());
    }

    private String startRun(String workflowName, String requestId) throws Exception {
        String body = mockMvc.perform(post("/workflows/{workflowName}/runs", workflowName)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\": \"%s\"}".formatted(requestId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.runId");
    }

    private ResultActions claim(String runId, String body) throws Exception {
        return mockMvc.perform(post("/runs/{runId}/claims", runId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
