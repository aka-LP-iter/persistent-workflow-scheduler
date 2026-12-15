package com.kjhaveri.scheduler.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Claims from any run see every run in the store, so each test gets a new context: an empty store, and run ids
// that start at run-1.
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class DispatchApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-91 (A) two runs of 3 steps, maxCount 4: the runs alternate, each run's steps in claim order")
    void runsTakeTurns() throws Exception {
        registerThreeSteps("wf");
        startRun("wf", "r1");
        startRun("wf", "r2");

        claim("{\"workerId\": \"worker-a\", \"maxCount\": 4}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"runId": "run-1", "stepId": "high", "attemptNumber": 1},
                         {"runId": "run-2", "stepId": "high", "attemptNumber": 1},
                         {"runId": "run-1", "stepId": "mid", "attemptNumber": 1},
                         {"runId": "run-2", "stepId": "mid", "attemptNumber": 1}]
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-95 (A) no runs at all: 200 []")
    void noRuns() throws Exception {
        claim("{\"workerId\": \"w1\", \"maxCount\": 5}")
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-95 (A) runs with nothing runnable: 200 []")
    void nothingRunnable() throws Exception {
        registerThreeSteps("wf");
        startRun("wf", "r1");
        claim("{\"workerId\": \"w1\", \"maxCount\": 5}").andExpect(status().isOk());

        claim("{\"workerId\": \"w1\", \"maxCount\": 5}")
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @ParameterizedTest(name = "T-96 (A) workerId {0} is 400 WORKER_ID_REQUIRED")
    @ValueSource(strings = {"\"\"", "\"   \"", "null"})
    void blankWorkerId(String workerId) throws Exception {
        claim("{\"workerId\": %s, \"maxCount\": 1}".formatted(workerId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WORKER_ID_REQUIRED"));
    }

    @Test
    @DisplayName("T-96 (A) a workerId of 129 characters is 400 ID_TOO_LONG")
    void tooLongWorkerId() throws Exception {
        claim("{\"workerId\": \"%s\", \"maxCount\": 1}".formatted("w".repeat(129)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ID_TOO_LONG"));
    }

    @Test
    @DisplayName("T-96 (A) a missing maxCount is 400 INVALID_MAX_COUNT")
    void missingMaxCount() throws Exception {
        claim("{\"workerId\": \"w1\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MAX_COUNT"));
    }

    @ParameterizedTest(name = "T-96 (A) maxCount {0} is 400 INVALID_MAX_COUNT")
    @ValueSource(strings = {"0", "-1"})
    void invalidMaxCount(String maxCount) throws Exception {
        claim("{\"workerId\": \"w1\", \"maxCount\": %s}".formatted(maxCount))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MAX_COUNT"));
    }

    @Test
    @DisplayName("T-96 (A) D-059 a blank workerId with maxCount 0 is 400 WORKER_ID_REQUIRED: workerId is checked first")
    void workerIdCheckedBeforeMaxCount() throws Exception {
        claim("{\"workerId\": \" \", \"maxCount\": 0}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WORKER_ID_REQUIRED"));
    }

    @Test
    @DisplayName("T-96 (A) D-038 a runId in the body is ignored: run-1 is first in turn, so the step comes from run-1")
    void runIdInBodyIsIgnored() throws Exception {
        registerThreeSteps("wf");
        startRun("wf", "r1");
        startRun("wf", "r2");

        claim("{\"runId\": \"run-2\", \"workerId\": \"w1\", \"maxCount\": 1}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"runId": "run-1", "stepId": "high", "attemptNumber": 1}]
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-96 (A) an unknown runId in the body is still 200, never 404")
    void unknownRunIdInBody() throws Exception {
        claim("{\"runId\": \"run-404\", \"workerId\": \"w1\", \"maxCount\": 1}")
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("spec §2.8 a step claimed from any run is in_progress in the run's summary")
    void claimedStepIsInProgress() throws Exception {
        registerThreeSteps("wf");
        startRun("wf", "r1");

        claim("{\"workerId\": \"worker-a\", \"maxCount\": 1}").andExpect(status().isOk());

        mockMvc.perform(get("/runs/{runId}", "run-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.steps[?(@.stepId == 'high')].status").value("in_progress"))
                .andExpect(jsonPath("$.steps[?(@.stepId == 'high')].lastWorkerId").value("worker-a"))
                .andExpect(jsonPath("$.steps[?(@.stepId == 'mid')].status").value("pending"));
    }

    /** Steps high, mid and low, with no dependencies, in that claim order. */
    private void registerThreeSteps(String workflowName) throws Exception {
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content("""
                        {"workflowName": "%s", "steps": [
                          {"stepId": "high", "priority": 3, "maxAttempts": 1},
                          {"stepId": "mid", "priority": 2, "maxAttempts": 1},
                          {"stepId": "low", "priority": 1, "maxAttempts": 1}]}
                        """.formatted(workflowName)))
                .andExpect(status().isCreated());
    }

    private void startRun(String workflowName, String requestId) throws Exception {
        mockMvc.perform(post("/workflows/{workflowName}/runs", workflowName)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\": \"%s\"}".formatted(requestId)))
                .andExpect(status().isCreated());
    }

    private ResultActions claim(String body) throws Exception {
        return mockMvc.perform(post("/claims").contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
