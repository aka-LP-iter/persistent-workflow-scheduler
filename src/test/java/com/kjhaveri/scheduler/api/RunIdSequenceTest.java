package com.kjhaveri.scheduler.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Expects exact run ids, so each test gets a new context and with it a new id counter (DispatchApiTest does the same).
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class RunIdSequenceTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-30 starting a run returns 201, run-1, running and its Location")
    void startsFirstRun() throws Exception {
        registerWorkflow("wf");

        startRun("wf", "req-1")
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/runs/run-1"))
                .andExpect(content().json("""
                        {"runId": "run-1", "workflowName": "wf", "runStatus": "running"}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-38 three different starts get run-1, run-2 and run-3")
    void idsAreSequential() throws Exception {
        registerWorkflow("wf-1");
        registerWorkflow("wf-2");

        startRun("wf-1", "req-1").andExpect(jsonPath("$.runId").value("run-1"));
        startRun("wf-1", "req-2").andExpect(jsonPath("$.runId").value("run-2"));
        startRun("wf-2", "req-1").andExpect(jsonPath("$.runId").value("run-3"));
    }

    private void registerWorkflow(String workflowName) throws Exception {
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content("""
                {"workflowName": "%s", "steps": [{"stepId": "a", "priority": 1, "maxAttempts": 1}]}
                """.formatted(workflowName))).andExpect(status().isCreated());
    }

    private ResultActions startRun(String workflowName, String requestId) throws Exception {
        return mockMvc.perform(post("/workflows/{workflowName}/runs", workflowName)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\": \"%s\"}".formatted(requestId)));
    }
}
