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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Full context, because @WebMvcTest skips JacksonConfig. Test classes share the context and its storage,
// so every test uses its own workflow name and none expects a fixed run id.
// Each workflow: a (priority 5, 2 attempts), b (priority 1, 1 attempt), c (priority 9, 2 attempts, on a).
// The first claim of 1 returns a.
@SpringBootTest
@AutoConfigureMockMvc
class CompleteApiTest {

    private static final String UNKNOWN_RUN = "run-does-not-exist";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-71 success returns 200 with exactly runId, stepId, stepStatus succeeded, attemptCount 1, runStatus running")
    void successResponse() throws Exception {
        String runId = startRunAndClaimA("t71-success");

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"success\"}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"runId": "%s", "stepId": "a", "stepStatus": "succeeded", "attemptCount": 1, "runStatus": "running"}
                        """.formatted(runId), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-71 fail with attempts left returns stepStatus pending, attemptCount 1")
    void retryResponse() throws Exception {
        String runId = startRunAndClaimA("t71-retry");

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"fail\"}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"runId": "%s", "stepId": "a", "stepStatus": "pending", "attemptCount": 1, "runStatus": "running"}
                        """.formatted(runId), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-71 fail on the last attempt (maxAttempts 1) returns stepStatus failed, attemptCount 1")
    void finalFailResponse() throws Exception {
        String runId = startRunAndClaimA("t71-failed");
        claim(runId, "w1", 1)
                .andExpect(content().json("[{\"stepId\": \"b\", \"attemptNumber\": 1}]", JsonCompareMode.STRICT));

        complete(runId, "b", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"fail\"}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"runId": "%s", "stepId": "b", "stepStatus": "failed", "attemptCount": 1, "runStatus": "running"}
                        """.formatted(runId), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-64 (A) completing a pending step is 409 STEP_NOT_IN_PROGRESS")
    void completePendingStep() throws Exception {
        String runId = startRunAndClaimA("t64-pending");

        complete(runId, "c", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"success\"}")
                .andExpect(status().isConflict())
                .andExpect(content().json("""
                        {"code": "STEP_NOT_IN_PROGRESS", "message": "The step is not in progress"}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-64 (A) completing a succeeded step, the same completion twice, is 409 STEP_NOT_IN_PROGRESS")
    void completeSucceededStep() throws Exception {
        String runId = startRunAndClaimA("t64-twice");
        String body = "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"success\"}";
        complete(runId, "a", body).andExpect(status().isOk());

        complete(runId, "a", body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STEP_NOT_IN_PROGRESS"));
    }

    @Test
    @DisplayName("T-65 (A) a different workerId is 409 WORKER_MISMATCH")
    void wrongWorker() throws Exception {
        String runId = startRunAndClaimA("t65");

        complete(runId, "a", "{\"workerId\": \"w2\", \"attemptNumber\": 1, \"result\": \"success\"}")
                .andExpect(status().isConflict())
                .andExpect(content().json("""
                        {"code": "WORKER_MISMATCH", "message": "The step was claimed by another worker"}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-66 (A) an old attemptNumber after the same worker claimed the retry is 409 ATTEMPT_MISMATCH")
    void staleAttempt() throws Exception {
        String runId = startRunAndClaimA("t66");
        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"fail\"}")
                .andExpect(status().isOk());
        claim(runId, "w1", 1)
                .andExpect(content().json("[{\"stepId\": \"a\", \"attemptNumber\": 2}]", JsonCompareMode.STRICT));

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"success\"}")
                .andExpect(status().isConflict())
                .andExpect(content().json("""
                        {"code": "ATTEMPT_MISMATCH", "message": "attemptNumber is not the step's current attempt"}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-67 result done is 400 INVALID_RESULT")
    void invalidResult() throws Exception {
        String runId = startRunAndClaimA("t67");

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"done\"}")
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {"code": "INVALID_RESULT", "message": "result must be success or fail"}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest(name = "T-67 result field [{0}] is 400 INVALID_RESULT")
    @ValueSource(strings = {", \"result\": \"SUCCESS\"", ", \"result\": null", ""})
    void otherInvalidResults(String resultField) throws Exception {
        String runId = startRunAndClaimA("t67-" + resultField.length());

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1%s}".formatted(resultField))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESULT"));
    }

    @Test
    @DisplayName("D-030 a result that is not a string is 400 MALFORMED_REQUEST")
    void resultAsNumber() throws Exception {
        String runId = startRunAndClaimA("t67-number");

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": 1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    @DisplayName("T-68 a missing attemptNumber is 400 INVALID_ATTEMPT_NUMBER")
    void missingAttemptNumber() throws Exception {
        String runId = startRunAndClaimA("t68-missing");

        complete(runId, "a", "{\"workerId\": \"w1\", \"result\": \"success\"}")
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {"code": "INVALID_ATTEMPT_NUMBER", "message": "attemptNumber must be at least 1"}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest(name = "T-68 attemptNumber {0} is 400 INVALID_ATTEMPT_NUMBER")
    @ValueSource(strings = {"0", "-1", "null"})
    void invalidAttemptNumber(String attemptNumber) throws Exception {
        String runId = startRunAndClaimA("t68-" + attemptNumber);

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": %s, \"result\": \"success\"}"
                .formatted(attemptNumber))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ATTEMPT_NUMBER"));
    }

    @Test
    @DisplayName("D-030 attemptNumber sent as a string is 400 MALFORMED_REQUEST")
    void attemptNumberAsString() throws Exception {
        String runId = startRunAndClaimA("t68-string");

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": \"1\", \"result\": \"success\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    @DisplayName("D-030 attemptNumber sent as 1.0 is 400 MALFORMED_REQUEST")
    void attemptNumberAsDecimal() throws Exception {
        String runId = startRunAndClaimA("t68-decimal");

        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1.0, \"result\": \"success\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    @DisplayName("T-69 an unknown stepId is 404 STEP_NOT_FOUND")
    void unknownStep() throws Exception {
        String runId = startRunAndClaimA("t69");

        complete(runId, "zzz", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"success\"}")
                .andExpect(status().isNotFound())
                .andExpect(content().json("""
                        {"code": "STEP_NOT_FOUND", "message": "No step has this id in the run"}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-70 an unknown run with bad input is 404 RUN_NOT_FOUND")
    void unknownRunBeforeInput() throws Exception {
        complete(UNKNOWN_RUN, "a", "{\"workerId\": \" \", \"attemptNumber\": 0, \"result\": \"done\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RUN_NOT_FOUND"));
    }

    @Test
    @DisplayName("T-70 bad input on an unknown step is 400, not STEP_NOT_FOUND")
    void inputBeforeStep() throws Exception {
        String runId = startRunAndClaimA("t70-input");

        complete(runId, "zzz", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"done\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESULT"));
    }

    @Test
    @DisplayName("T-70 a step not in progress with a wrong worker is 409 STEP_NOT_IN_PROGRESS")
    void notInProgressBeforeWorker() throws Exception {
        String runId = startRunAndClaimA("t70-status");

        complete(runId, "b", "{\"workerId\": \"w2\", \"attemptNumber\": 1, \"result\": \"success\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STEP_NOT_IN_PROGRESS"));
    }

    @Test
    @DisplayName("T-70 a wrong worker with a wrong attempt is 409 WORKER_MISMATCH")
    void workerBeforeAttempt() throws Exception {
        String runId = startRunAndClaimA("t70-worker");

        complete(runId, "a", "{\"workerId\": \"w2\", \"attemptNumber\": 2, \"result\": \"success\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKER_MISMATCH"));
    }

    @Test
    @DisplayName("T-73 the exercise's body with runId and stepId in it gives the same response as without them")
    void exerciseBody() throws Exception {
        registerWorkflow("t73");
        String withIdsInBody = startRun("t73", "r1");
        String withoutIdsInBody = startRun("t73", "r2");
        claim(withIdsInBody, "worker-a", 1).andExpect(status().isOk());
        claim(withoutIdsInBody, "worker-a", 1).andExpect(status().isOk());

        String expected = complete(withoutIdsInBody, "a",
                "{\"workerId\": \"worker-a\", \"attemptNumber\": 1, \"result\": \"success\"}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()
                .replace(withoutIdsInBody, withIdsInBody);

        complete(withIdsInBody, "a", """
                {"runId": "%s", "stepId": "a", "workerId": "worker-a", "attemptNumber": 1, "result": "success"}
                """.formatted(withIdsInBody))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-73 D-038 a body stepId and runId that differ from the URL's are ignored: the URL's step completes")
    void urlIdsWin() throws Exception {
        String runId = startRunAndClaimA("t73-url");

        complete(runId, "a", """
                {"runId": "%s", "stepId": "c", "workerId": "w1", "attemptNumber": 1, "result": "success"}
                """.formatted(UNKNOWN_RUN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runId").value(runId))
                .andExpect(jsonPath("$.stepId").value("a"));
        mockMvc.perform(get("/runs/{runId}", runId))
                .andExpect(jsonPath("$.steps[?(@.stepId == 'a')].status").value("succeeded"))
                .andExpect(jsonPath("$.steps[?(@.stepId == 'c')].status").value("pending"));
    }

    @Test
    @DisplayName("T-73 a workerId of 129 characters is 400 ID_TOO_LONG")
    void tooLongWorkerId() throws Exception {
        String runId = startRunAndClaimA("t73-long");

        complete(runId, "a", "{\"workerId\": \"%s\", \"attemptNumber\": 1, \"result\": \"success\"}"
                .formatted("w".repeat(129)))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {"code": "ID_TOO_LONG", "message": "workerId can have at most 128 characters"}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest(name = "workerId field [{0}] is 400 WORKER_ID_REQUIRED")
    @ValueSource(strings = {"\"workerId\": \" \", ", "\"workerId\": null, ", ""})
    void blankWorkerId(String workerIdField) throws Exception {
        String runId = startRunAndClaimA("complete-blank-" + workerIdField.length());

        complete(runId, "a", "{%s\"attemptNumber\": 1, \"result\": \"success\"}".formatted(workerIdField))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {"code": "WORKER_ID_REQUIRED", "message": "workerId is required"}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("a retried step is claimable again at once, and completing attempt 2 succeeds (D-010)")
    void retryThenSucceed() throws Exception {
        String runId = startRunAndClaimA("complete-retry");
        complete(runId, "a", "{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"fail\"}")
                .andExpect(status().isOk());
        claim(runId, "w2", 1)
                .andExpect(content().json("[{\"stepId\": \"a\", \"attemptNumber\": 2}]", JsonCompareMode.STRICT));

        complete(runId, "a", "{\"workerId\": \"w2\", \"attemptNumber\": 2, \"result\": \"success\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stepStatus").value("succeeded"))
                .andExpect(jsonPath("$.attemptCount").value(2));
        claim(runId, "w2", 1)
                .andExpect(content().json("[{\"stepId\": \"c\", \"attemptNumber\": 1}]", JsonCompareMode.STRICT));
    }

    private String startRunAndClaimA(String workflowName) throws Exception {
        registerWorkflow(workflowName);
        String runId = startRun(workflowName, "r1");
        claim(runId, "w1", 1)
                .andExpect(content().json("[{\"stepId\": \"a\", \"attemptNumber\": 1}]", JsonCompareMode.STRICT));
        return runId;
    }

    private void registerWorkflow(String workflowName) throws Exception {
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content("""
                        {"workflowName": "%s", "steps": [
                          {"stepId": "a", "priority": 5, "maxAttempts": 2},
                          {"stepId": "b", "priority": 1, "maxAttempts": 1},
                          {"stepId": "c", "priority": 9, "maxAttempts": 2, "dependencies": ["a"]}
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

    private ResultActions claim(String runId, String workerId, int maxCount) throws Exception {
        return mockMvc.perform(post("/runs/{runId}/claims", runId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\": \"%s\", \"maxCount\": %d}".formatted(workerId, maxCount)));
    }

    private ResultActions complete(String runId, String stepId, String body) throws Exception {
        return mockMvc.perform(post("/runs/{runId}/steps/{stepId}/completions", runId, stepId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
