package com.kjhaveri.scheduler.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// T-105, D-067: a body over 1 MB is rejected before Jackson reads it. Shares the context: each test uses its own names.
@SpringBootTest
@AutoConfigureMockMvc
class BodySizeLimitTest {

    private static final int ONE_MB = 1_048_576;
    private static final String TOO_LARGE = """
            {"code": "BODY_TOO_LARGE", "message": "Request body is larger than 1 MB"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-105 a registration body of 1 MB + 1 byte with Content-Length is 400 BODY_TOO_LARGE and stores nothing")
    void oversizedWithContentLength() throws Exception {
        byte[] body = padded("{\"workflowName\": \"t105-big\", \"steps\": [{\"stepId\": \"a\", \"priority\": 1, \"maxAttempts\": 1}]}",
                ONE_MB + 1);

        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().json(TOO_LARGE, JsonCompareMode.STRICT));
        mockMvc.perform(get("/workflows/{workflowName}", "t105-big")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("T-105 the same body with no Content-Length (length unknown, as for a chunked body) is 400 BODY_TOO_LARGE")
    void oversizedWithoutContentLength() throws Exception {
        byte[] body = padded("{\"workflowName\": \"t105-chunked\", \"steps\": [{\"stepId\": \"a\", \"priority\": 1, \"maxAttempts\": 1}]}",
                ONE_MB + 1);

        mockMvc.perform(withUnknownLength("/workflows", body))
                .andExpect(status().isBadRequest())
                .andExpect(content().json(TOO_LARGE, JsonCompareMode.STRICT));
        mockMvc.perform(get("/workflows/{workflowName}", "t105-chunked")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("T-105 a body of exactly 1 MB is read as usual, with or without Content-Length")
    void exactlyOneMegabyteIsAccepted() throws Exception {
        byte[] body = padded("{\"workerId\": \"w1\", \"maxCount\": 1}", ONE_MB);
        assertThat(body).hasSize(ONE_MB);

        mockMvc.perform(post("/claims").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mockMvc.perform(withUnknownLength("/claims", body))
                .andExpect(status().isOk());
    }

    @ParameterizedTest(name = "T-105 an oversized body to {0} is 400 BODY_TOO_LARGE")
    @ValueSource(strings = {
            "/workflows/t105-any/runs",
            "/runs/run-t105/claims",
            "/runs/run-t105/steps/a/completions",
            "/claims"})
    void everyBodyEndpointIsLimited(String path) throws Exception {
        byte[] body = padded("{\"requestId\": \"r\", \"workerId\": \"w1\", \"maxCount\": 1}", ONE_MB + 1);

        mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().json(TOO_LARGE, JsonCompareMode.STRICT));
    }

    /** A POST whose length the server cannot know in advance, so only reading the body can find its size. */
    private static RequestBuilder withUnknownLength(String path, byte[] body) {
        return servletContext -> {
            MockHttpServletRequest request = new MockHttpServletRequest(servletContext, "POST", path) {
                @Override
                public int getContentLength() {
                    return -1;
                }

                @Override
                public long getContentLengthLong() {
                    return -1;
                }
            };
            request.setContentType(MediaType.APPLICATION_JSON_VALUE);
            request.setContent(body);
            return request;
        };
    }

    /** {@code json} followed by spaces, {@code size} bytes in all: still valid JSON. */
    private static byte[] padded(String json, int size) {
        byte[] start = json.getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[size];
        Arrays.fill(body, (byte) ' ');
        System.arraycopy(start, 0, body, 0, start.length);
        return body;
    }
}
