package com.kjhaveri.scheduler.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Full context, because @WebMvcTest skips JacksonConfig. Test classes share the context and its storage,
// so every test uses its own workflow name.
@SpringBootTest
@AutoConfigureMockMvc
class WorkflowApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-10 registering a valid definition returns 201, the stored definition and its Location")
    void registersValidDefinition() throws Exception {
        String definition = """
                {
                  "workflowName": "model-publish",
                  "steps": [
                    {"stepId": "load-model", "priority": 10, "maxAttempts": 1, "dependencies": []},
                    {"stepId": "validate-schema", "priority": 9, "maxAttempts": 2, "dependencies": ["load-model"]},
                    {"stepId": "write-audit", "priority": 5, "maxAttempts": 1, "dependencies": ["load-model"]},
                    {"stepId": "persist-metadata", "priority": 8, "maxAttempts": 1, "dependencies": ["validate-schema"]},
                    {"stepId": "publish-event", "priority": 7, "maxAttempts": 1,
                     "dependencies": ["persist-metadata", "write-audit"]}
                  ]
                }
                """;

        register(definition)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/workflows/model-publish"))
                .andExpect(content().json(definition, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-16 missing or null priority returns 400 with PRIORITY_REQUIRED and stores nothing")
    void missingPriority() throws Exception {
        register("""
                {"workflowName": "t16", "steps": [
                  {"stepId": "a", "maxAttempts": 1},
                  {"stepId": "b", "priority": null, "maxAttempts": 1}
                ]}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_WORKFLOW_DEFINITION"))
                .andExpect(jsonPath("$.details", hasSize(2)))
                .andExpect(jsonPath("$.details[0].code").value("PRIORITY_REQUIRED"))
                .andExpect(jsonPath("$.details[0].field").value("steps[0].priority"))
                .andExpect(jsonPath("$.details[1].code").value("PRIORITY_REQUIRED"))
                .andExpect(jsonPath("$.details[1].field").value("steps[1].priority"));

        mockMvc.perform(get("/workflows/t16")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("T-20 different problems are all in details, in request order, with the cycle last")
    void severalProblems() throws Exception {
        register("""
                {"workflowName": "t20", "steps": [
                  null,
                  {"stepId": "a", "priority": 1, "maxAttempts": 1, "dependencies": ["ghost", "b"]},
                  {"stepId": "b", "priority": 1, "maxAttempts": 1, "dependencies": ["a"]}
                ]}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {
                          "code": "INVALID_WORKFLOW_DEFINITION",
                          "message": "Workflow definition has 5 problems",
                          "details": [
                            {"code": "STEP_ID_REQUIRED", "message": "stepId is required", "field": "steps[0].stepId"},
                            {"code": "PRIORITY_REQUIRED", "message": "priority is required", "field": "steps[0].priority"},
                            {"code": "INVALID_MAX_ATTEMPTS", "message": "maxAttempts must be at least 1",
                             "field": "steps[0].maxAttempts"},
                            {"code": "UNKNOWN_DEPENDENCY", "message": "No step has this stepId",
                             "field": "steps[1].dependencies[0]"},
                            {"code": "DEPENDENCY_CYCLE",
                             "message": "These steps are in or behind a dependency cycle: a, b"}
                          ]
                        }
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-24 registering the same name twice returns 409 and keeps the first definition")
    void duplicateName() throws Exception {
        String first = register(oneStepDefinition("t24", 1)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        register(oneStepDefinition("t24", 2))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKFLOW_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.details").doesNotExist());

        mockMvc.perform(get("/workflows/t24")).andExpect(content().json(first, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-24 an invalid definition returns 400 even if its name is taken")
    void invalidDefinitionWithTakenName() throws Exception {
        register(oneStepDefinition("t24-invalid", 1)).andExpect(status().isCreated());

        register("""
                {"workflowName": "t24-invalid", "steps": []}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_WORKFLOW_DEFINITION"));
    }

    @Test
    @DisplayName("T-29 the returned Location serves the same body as the 201, also for a name with a space")
    void readsDefinitionBack() throws Exception {
        assertReadableAtLocation("t29", "/workflows/t29");
        assertReadableAtLocation("my workflow", "/workflows/my%20workflow");
    }

    @Test
    @DisplayName("T-29 an unknown workflow returns 404 WORKFLOW_NOT_FOUND without repeating the name")
    void unknownWorkflow() throws Exception {
        mockMvc.perform(get("/workflows/no-such-workflow"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WORKFLOW_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("No workflow has this name"));
    }

    private void assertReadableAtLocation(String workflowName, String expectedLocation) throws Exception {
        MockHttpServletResponse created = register(oneStepDefinition(workflowName, 1))
                .andExpect(status().isCreated())
                .andReturn().getResponse();
        assertThat(created.getHeader("Location")).isEqualTo(expectedLocation);

        mockMvc.perform(get(URI.create(expectedLocation)))
                .andExpect(status().isOk())
                .andExpect(content().json(created.getContentAsString(), JsonCompareMode.STRICT));
    }

    private ResultActions register(String body) throws Exception {
        return mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String oneStepDefinition(String workflowName, int priority) {
        return """
                {"workflowName": "%s", "steps": [{"stepId": "a", "priority": %d, "maxAttempts": 1}]}
                """.formatted(workflowName, priority);
    }
}
