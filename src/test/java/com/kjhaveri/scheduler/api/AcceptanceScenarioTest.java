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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The golden scenario of spec §6, through the API. The request bodies of steps 1 to 7 are copied from
 * {@code docs/assessment.md} unchanged, extra {@code workflowName}, {@code runId} and {@code stepId} included (D-038).
 * Each test gets a new context, so the run is {@code run-1}. The extra property gives this class a context of its
 * own, so the {@code model-publish} workflow it leaves behind never reaches another test class (WorkflowApiTest
 * registers the same name).
 */
@SpringBootTest(properties = "scheduler.test.context=acceptance-scenario")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class AcceptanceScenarioTest {

    private static final String DEFINITION = """
            {   "workflowName": "model-publish",   "steps": [     { "stepId": "load-model", "priority": 10, "maxAttempts": 1, "dependencies": [] },     { "stepId": "validate-schema", "priority": 9, "maxAttempts": 2, "dependencies": ["load-model"] },     { "stepId": "write-audit", "priority": 5, "maxAttempts": 1, "dependencies": ["load-model"] },     { "stepId": "persist-metadata", "priority": 8, "maxAttempts": 1, "dependencies": ["validate-schema"] },     { "stepId": "publish-event", "priority": 7, "maxAttempts": 1, "dependencies": ["persist-metadata", "write-audit"] }   ] }
            """;

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-100 golden scenario steps 1 to 7 with the exercise's bodies give the exact outputs")
    void goldenScenario() throws Exception {
        runSteps1To7();
    }

    @Test
    @DisplayName("T-101 continuation 8 to 11: every step succeeds and the run is succeeded")
    void continuationSucceeds() throws Exception {
        runSteps1To7();

        complete("validate-schema", """
                { "runId": "run-1", "stepId": "validate-schema", "workerId": "worker-b", "attemptNumber": 2, "result": "success" }
                """, """
                {"runId": "run-1", "stepId": "validate-schema", "stepStatus": "succeeded", "attemptCount": 2, "runStatus": "running"}
                """);
        claim("worker-b", """
                [ { "stepId": "persist-metadata", "attemptNumber": 1 } ]
                """);
        complete("persist-metadata", """
                { "runId": "run-1", "stepId": "persist-metadata", "workerId": "worker-b", "attemptNumber": 1, "result": "success" }
                """, """
                {"runId": "run-1", "stepId": "persist-metadata", "stepStatus": "succeeded", "attemptCount": 1, "runStatus": "running"}
                """);
        claim("worker-b", """
                [ { "stepId": "publish-event", "attemptNumber": 1 } ]
                """);
        complete("publish-event", """
                { "runId": "run-1", "stepId": "publish-event", "workerId": "worker-b", "attemptNumber": 1, "result": "success" }
                """, """
                {"runId": "run-1", "stepId": "publish-event", "stepStatus": "succeeded", "attemptCount": 1, "runStatus": "succeeded"}
                """);

        summary("""
                {
                  "runId": "run-1",
                  "workflowName": "model-publish",
                  "runStatus": "succeeded",
                  "steps": [
                    { "stepId": "load-model", "status": "succeeded", "attemptCount": 1, "lastWorkerId": "worker-a" },
                    { "stepId": "persist-metadata", "status": "succeeded", "attemptCount": 1, "lastWorkerId": "worker-b" },
                    { "stepId": "publish-event", "status": "succeeded", "attemptCount": 1, "lastWorkerId": "worker-b" },
                    { "stepId": "validate-schema", "status": "succeeded", "attemptCount": 2, "lastWorkerId": "worker-b" },
                    { "stepId": "write-audit", "status": "succeeded", "attemptCount": 1, "lastWorkerId": "worker-a" }
                  ]
                }
                """);
    }

    @Test
    @DisplayName("T-102 failure variant: validate-schema failed, its dependents blocked, run failed, nothing left to claim")
    void failureVariant() throws Exception {
        runSteps1To7();

        complete("validate-schema", """
                { "runId": "run-1", "stepId": "validate-schema", "workerId": "worker-b", "attemptNumber": 2, "result": "fail" }
                """, """
                {"runId": "run-1", "stepId": "validate-schema", "stepStatus": "failed", "attemptCount": 2, "runStatus": "failed"}
                """);

        summary("""
                {
                  "runId": "run-1",
                  "workflowName": "model-publish",
                  "runStatus": "failed",
                  "steps": [
                    { "stepId": "load-model", "status": "succeeded", "attemptCount": 1, "lastWorkerId": "worker-a" },
                    { "stepId": "persist-metadata", "status": "blocked", "attemptCount": 0, "lastWorkerId": null },
                    { "stepId": "publish-event", "status": "blocked", "attemptCount": 0, "lastWorkerId": null },
                    { "stepId": "validate-schema", "status": "failed", "attemptCount": 2, "lastWorkerId": "worker-b" },
                    { "stepId": "write-audit", "status": "succeeded", "attemptCount": 1, "lastWorkerId": "worker-a" }
                  ]
                }
                """);
        claim("worker-b", "[]");
    }

    /** Spec §6 steps 1 to 7, with the exercise's request and response bodies. */
    private void runSteps1To7() throws Exception {
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content(DEFINITION))
                .andExpect(status().isCreated());

        // 1. Start run
        mockMvc.perform(post("/workflows/{workflowName}/runs", "model-publish")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "workflowName": "model-publish", "requestId": "req-1001" }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/runs/run-1"))
                .andExpect(content().json("""
                        { "runId": "run-1", "workflowName": "model-publish", "runStatus": "running" }
                        """, JsonCompareMode.STRICT));

        // 2. Claim
        claim("worker-a", """
                [   { "stepId": "load-model", "attemptNumber": 1 } ]
                """);

        // 3. Complete load-model
        complete("load-model", """
                { "runId": "run-1", "stepId": "load-model", "workerId": "worker-a", "attemptNumber": 1, "result": "success" }
                """, """
                {"runId": "run-1", "stepId": "load-model", "stepStatus": "succeeded", "attemptCount": 1, "runStatus": "running"}
                """);

        // 4. Claim again
        claim("worker-a", """
                [   { "stepId": "validate-schema", "attemptNumber": 1 },   { "stepId": "write-audit", "attemptNumber": 1 } ]
                """);

        // 5 and 6. One success and one failure
        complete("write-audit", """
                { "runId": "run-1", "stepId": "write-audit", "workerId": "worker-a", "attemptNumber": 1, "result": "success" }
                """, """
                {"runId": "run-1", "stepId": "write-audit", "stepStatus": "succeeded", "attemptCount": 1, "runStatus": "running"}
                """);
        complete("validate-schema", """
                { "runId": "run-1", "stepId": "validate-schema", "workerId": "worker-a", "attemptNumber": 1, "result": "fail" }
                """, """
                {"runId": "run-1", "stepId": "validate-schema", "stepStatus": "pending", "attemptCount": 1, "runStatus": "running"}
                """);

        // 7. Claim again, by worker-b
        claim("worker-b", """
                [   { "stepId": "validate-schema", "attemptNumber": 2 } ]
                """);
    }

    /** Claims with the exercise's claim body for this worker and checks the exact response. */
    private void claim(String workerId, String expected) throws Exception {
        mockMvc.perform(post("/runs/{runId}/claims", "run-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "runId": "run-1", "workerId": "%s", "maxCount": 2 }
                                """.formatted(workerId)))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    private void complete(String stepId, String body, String expected) throws Exception {
        mockMvc.perform(post("/runs/{runId}/steps/{stepId}/completions", "run-1", stepId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    private void summary(String expected) throws Exception {
        mockMvc.perform(get("/runs/{runId}", "run-1"))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }
}
