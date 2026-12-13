package com.kjhaveri.scheduler.api;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// D-047: the answer is always JSON, so an Accept header can never turn a client error into a 500.
@SpringBootTest
@AutoConfigureMockMvc
class AcceptHeaderTest {

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest(name = "T-08 a valid definition sent with Accept [{0}] returns 201 as JSON")
    @ValueSource(strings = {"application/xml", "text/html", "not-a-media-type"})
    void success(String accept) throws Exception {
        String workflowName = "t08 " + accept.replace('/', '-');

        mockMvc.perform(post("/workflows").header("Accept", accept)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"workflowName": "%s", "steps": [{"stepId": "a", "priority": 1, "maxAttempts": 1}]}
                                """.formatted(workflowName)))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.workflowName").value(workflowName));
    }

    @ParameterizedTest(name = "T-08 errors keep their status and JSON body with Accept [{0}]")
    @ValueSource(strings = {"application/xml", "text/html", "not-a-media-type"})
    void errors(String accept) throws Exception {
        mockMvc.perform(post("/workflows").header("Accept", accept)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_WORKFLOW_DEFINITION"));
        mockMvc.perform(get("/workflows/no-such-workflow").header("Accept", accept))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WORKFLOW_NOT_FOUND"));
        mockMvc.perform(get("/no/such/path").header("Accept", accept))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ENDPOINT_NOT_FOUND"));
    }
}
