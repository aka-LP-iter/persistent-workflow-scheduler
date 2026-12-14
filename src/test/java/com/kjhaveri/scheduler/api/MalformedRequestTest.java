package com.kjhaveri.scheduler.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// A test-only controller, because T-03 is about any POST endpoint, not one in particular.
@WebMvcTest(controllers = MalformedRequestTest.TestEchoController.class)
@Import({GlobalErrorHandler.class, MalformedRequestTest.TestEchoController.class})
class MalformedRequestTest {

    /** Written out, not taken from GlobalErrorHandler, so a change to the API text is noticed. */
    private static final String EXPECTED_MESSAGE =
            "Request body is not valid JSON, or has wrong types, repeated fields, or unknown fields where they are not allowed";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-03 invalid JSON syntax returns 400 MALFORMED_REQUEST with the standard error body")
    void invalidJsonSyntax() throws Exception {
        mockMvc.perform(post("/test/echo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"a\", \"count\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.message").value(EXPECTED_MESSAGE))
                .andExpect(jsonPath("$.details").doesNotExist())
                .andExpect(jsonPath("$.*", hasSize(2)));
    }

    @Test
    @DisplayName("T-03 wrong field type returns 400 MALFORMED_REQUEST with the standard error body")
    void wrongFieldType() throws Exception {
        mockMvc.perform(post("/test/echo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"a\", \"count\": \"abc\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.message").value(EXPECTED_MESSAGE))
                .andExpect(jsonPath("$.details").doesNotExist())
                .andExpect(jsonPath("$.*", hasSize(2)));
    }

    @RestController
    static class TestEchoController {

        record EchoRequest(String name, int count) {
        }

        @PostMapping("/test/echo")
        EchoRequest echo(@RequestBody EchoRequest request) {
            return request;
        }
    }
}
