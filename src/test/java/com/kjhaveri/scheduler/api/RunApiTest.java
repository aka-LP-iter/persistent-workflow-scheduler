package com.kjhaveri.scheduler.api;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.net.URI;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Full context, because @WebMvcTest skips JacksonConfig. Test classes share the context and its storage,
// so every test uses its own workflow name and none expects a fixed run id (see RunIdSequenceTest).
@SpringBootTest
@AutoConfigureMockMvc
class RunApiTest {

    private static final String UNKNOWN_WORKFLOW = "no-such-workflow";

    @Autowired
    private MockMvc mockMvc;

    // --- Start run ---

    @ParameterizedTest(name = "T-30 workflowName [{1}] in the body is accepted, and the URL''s [{0}] is used")
    @CsvSource({"t30, t30", "t30-url, t30-body"})
    void ignoresWorkflowNameInBody(String nameInUrl, String nameInBody) throws Exception {
        registerWorkflow(nameInUrl);

        start(nameInUrl, """
                {"workflowName": "%s", "requestId": "req-1001"}
                """.formatted(nameInBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.workflowName").value(nameInUrl));
    }

    @Test
    @DisplayName("T-31 repeating a start returns 200 and the same run, without a Location")
    void repeatedStart() throws Exception {
        registerWorkflow("t31");
        String runId = runIdOf(startWithRequestId("t31", "r1").andExpect(status().isCreated()));

        startWithRequestId("t31", "r1")
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.runId").value(runId))
                .andExpect(jsonPath("$.workflowName").value("t31"))
                .andExpect(jsonPath("$.runStatus").value("running"));
    }

    @Test
    @DisplayName("T-32 the same requestId for another workflow starts a new run")
    void sameRequestIdForAnotherWorkflow() throws Exception {
        registerWorkflow("t32-a");
        registerWorkflow("t32-b");

        String first = runIdOf(startWithRequestId("t32-a", "r1").andExpect(status().isCreated()));
        String second = runIdOf(startWithRequestId("t32-b", "r1").andExpect(status().isCreated()));

        assertThat(second).isNotEqualTo(first);
    }

    @Test
    @DisplayName("T-32 a requestId with a leading space is a different request")
    void requestIdIsNotTrimmed() throws Exception {
        registerWorkflow("t32-space");

        String first = runIdOf(startWithRequestId("t32-space", "r1").andExpect(status().isCreated()));
        String second = runIdOf(startWithRequestId("t32-space", " r1").andExpect(status().isCreated()));

        assertThat(second).isNotEqualTo(first);
    }

    @Test
    @DisplayName("T-32 a requestId that differs only in upper and lower case is a different request")
    void requestIdIsCaseSensitive() throws Exception {
        registerWorkflow("t32-case");

        String first = runIdOf(startWithRequestId("t32-case", "r1").andExpect(status().isCreated()));
        String second = runIdOf(startWithRequestId("t32-case", "R1").andExpect(status().isCreated()));

        assertThat(second).isNotEqualTo(first);
    }

    @ParameterizedTest(name = "T-33 body {0} is REQUEST_ID_REQUIRED")
    @ValueSource(strings = {"{}", "{\"requestId\": null}", "{\"requestId\": \"\"}", "{\"requestId\": \"  \"}"})
    void missingRequestId(String body) throws Exception {
        registerWorkflowIfAbsent("t33");

        start("t33", body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_ID_REQUIRED"))
                .andExpect(jsonPath("$.message").value("requestId is required"))
                .andExpect(jsonPath("$.details").doesNotExist());
    }

    @Test
    @DisplayName("T-33 a requestId of 129 characters is ID_TOO_LONG, without repeating it; 128 are accepted")
    void tooLongRequestId() throws Exception {
        registerWorkflow("t33-long");

        startWithRequestId("t33-long", "x".repeat(129))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ID_TOO_LONG"))
                .andExpect(jsonPath("$.message").value("requestId can have at most 128 characters"));
        startWithRequestId("t33-long", "x".repeat(128)).andExpect(status().isCreated());
    }

    @ParameterizedTest(name = "T-34 an unknown workflow with a {0} requestId is WORKFLOW_NOT_FOUND, without repeating the name")
    @MethodSource("validAndInvalidRequestIds")
    void unknownWorkflow(String description, String requestId) throws Exception {
        startWithRequestId(UNKNOWN_WORKFLOW, requestId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WORKFLOW_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("No workflow has this name"));
    }

    private static Stream<Arguments> validAndInvalidRequestIds() {
        return Stream.of(
                Arguments.of("valid", "r1"),
                Arguments.of("blank", "  "),
                Arguments.of("too long", "x".repeat(129)));
    }

    // D-030 and D-048; the unknown workflow shows that the body is parsed before any other check (D-049).
    @ParameterizedTest(name = "body {0} is MALFORMED_REQUEST, even for an unknown workflow")
    @ValueSource(strings = {"{\"requestId\": 1001}", "{\"requestId\": \"r1\", \"requestId\": \"r2\"}", "{\"requestId\":"})
    void malformedBody(String body) throws Exception {
        start(UNKNOWN_WORKFLOW, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    // --- Run summary ---

    @Test
    @DisplayName("T-36 the Location of a new run serves its summary: steps sorted by stepId, pending and never claimed")
    void summaryOfNewRun() throws Exception {
        registerWorkflow("t36");
        ResultActions started = startWithRequestId("t36", "r1").andExpect(status().isCreated());
        String location = started.andReturn().getResponse().getHeader("Location");

        mockMvc.perform(get(URI.create(location)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {
                          "runId": "%s",
                          "workflowName": "t36",
                          "runStatus": "running",
                          "steps": [
                            {"stepId": "B", "status": "pending", "attemptCount": 0, "lastWorkerId": null},
                            {"stepId": "a", "status": "pending", "attemptCount": 0, "lastWorkerId": null},
                            {"stepId": "b", "status": "pending", "attemptCount": 0, "lastWorkerId": null}
                          ]
                        }
                        """.formatted(runIdOf(started)), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-37 the summary of an unknown run is RUN_NOT_FOUND, without repeating the id")
    void unknownRun() throws Exception {
        mockMvc.perform(get("/runs/no-such-run"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RUN_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("No run has this id"))
                .andExpect(jsonPath("$.details").doesNotExist());
    }

    // --- Finished runs ---

    @Test
    @DisplayName("T-84 (A) a two-step run that succeeds: the last completion and the summary say succeeded")
    void succeededRun() throws Exception {
        registerChain("t84");
        String runId = runIdOf(startWithRequestId("t84", "r1").andExpect(status().isCreated()));

        succeedChain(runId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stepStatus").value("succeeded"))
                .andExpect(jsonPath("$.runStatus").value("succeeded"));

        mockMvc.perform(get("/runs/{runId}", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runStatus").value("succeeded"));
    }

    @Test
    @DisplayName("T-85 (A) a→b, a fails for good: the completion says failed; the summary shows a failed, b blocked")
    void failedRun() throws Exception {
        registerChain("t85");
        String runId = runIdOf(startWithRequestId("t85", "r1").andExpect(status().isCreated()));

        failFirstStep(runId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stepStatus").value("failed"))
                .andExpect(jsonPath("$.runStatus").value("failed"));

        mockMvc.perform(get("/runs/{runId}", runId))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"runId": "%s", "workflowName": "t85", "runStatus": "failed",
                         "steps": [
                           {"stepId": "a", "status": "failed", "attemptCount": 1, "lastWorkerId": "w1"},
                           {"stepId": "b", "status": "blocked", "attemptCount": 0, "lastWorkerId": null}
                         ]}
                        """.formatted(runId), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-89 repeating a start after the run succeeded returns 200, the same runId and succeeded")
    void repeatedStartAfterSuccess() throws Exception {
        registerChain("t89-ok");
        String runId = runIdOf(startWithRequestId("t89-ok", "r1").andExpect(status().isCreated()));
        succeedChain(runId).andExpect(status().isOk());

        startWithRequestId("t89-ok", "r1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runId").value(runId))
                .andExpect(jsonPath("$.runStatus").value("succeeded"));
    }

    @Test
    @DisplayName("T-89 repeating a start after the run failed returns 200, the same runId and failed")
    void repeatedStartAfterFailure() throws Exception {
        registerChain("t89-fail");
        String runId = runIdOf(startWithRequestId("t89-fail", "r1").andExpect(status().isCreated()));
        failFirstStep(runId).andExpect(status().isOk());

        startWithRequestId("t89-fail", "r1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runId").value(runId))
                .andExpect(jsonPath("$.runStatus").value("failed"));
    }

    // --- Helpers ---

    /** a, then b which depends on a; one attempt each. */
    private void registerChain(String workflowName) throws Exception {
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content("""
                        {"workflowName": "%s", "steps": [
                          {"stepId": "a", "priority": 1, "maxAttempts": 1},
                          {"stepId": "b", "priority": 1, "maxAttempts": 1, "dependencies": ["a"]}
                        ]}
                        """.formatted(workflowName)))
                .andExpect(status().isCreated());
    }

    /** Claims and succeeds a, then b, as w1; returns b's completion. */
    private ResultActions succeedChain(String runId) throws Exception {
        claimOne(runId);
        complete(runId, "a", "success").andExpect(status().isOk())
                .andExpect(jsonPath("$.runStatus").value("running"));
        claimOne(runId);
        return complete(runId, "b", "success");
    }

    /** Claims a as w1 and fails its only attempt. */
    private ResultActions failFirstStep(String runId) throws Exception {
        claimOne(runId);
        return complete(runId, "a", "fail");
    }

    private void claimOne(String runId) throws Exception {
        mockMvc.perform(post("/runs/{runId}/claims", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workerId\": \"w1\", \"maxCount\": 1}"))
                .andExpect(status().isOk());
    }

    private ResultActions complete(String runId, String stepId, String result) throws Exception {
        return mockMvc.perform(post("/runs/{runId}/steps/{stepId}/completions", runId, stepId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\": \"w1\", \"attemptNumber\": 1, \"result\": \"%s\"}".formatted(result)));
    }

    private void registerWorkflow(String workflowName) throws Exception {
        register(workflowName).andExpect(status().isCreated());
    }

    /** For parameterized tests whose cases share one workflow. */
    private void registerWorkflowIfAbsent(String workflowName) throws Exception {
        register(workflowName);
    }

    private ResultActions register(String workflowName) throws Exception {
        return mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content("""
                {"workflowName": "%s", "steps": [
                  {"stepId": "b", "priority": 1, "maxAttempts": 1},
                  {"stepId": "a", "priority": 1, "maxAttempts": 1},
                  {"stepId": "B", "priority": 1, "maxAttempts": 1, "dependencies": ["a"]}
                ]}
                """.formatted(workflowName)));
    }

    private ResultActions startWithRequestId(String workflowName, String requestId) throws Exception {
        return start(workflowName, "{\"requestId\": \"%s\"}".formatted(requestId));
    }

    private ResultActions start(String workflowName, String body) throws Exception {
        return mockMvc.perform(post("/workflows/{workflowName}/runs", workflowName)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String runIdOf(ResultActions started) throws Exception {
        return JsonPath.read(started.andReturn().getResponse().getContentAsString(), "$.runId");
    }
}
