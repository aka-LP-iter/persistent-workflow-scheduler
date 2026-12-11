package com.kjhaveri.scheduler.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// D-027: errors raised by the framework, not by our code, still use the standard body.
@WebMvcTest(controllers = FrameworkErrorTest.TestController.class)
@Import({GlobalErrorHandler.class, FrameworkErrorTest.TestController.class})
class FrameworkErrorTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-04 unknown path returns 404 ENDPOINT_NOT_FOUND with the standard error body")
    void unknownPath() throws Exception {
        expectStandardBody(mockMvc.perform(get("/no/such/path")), "ENDPOINT_NOT_FOUND")
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("T-04 wrong HTTP method returns 405 METHOD_NOT_ALLOWED with an Allow header")
    void wrongMethod() throws Exception {
        expectStandardBody(mockMvc.perform(get("/test/echo")), "METHOD_NOT_ALLOWED")
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "POST"));
    }

    @Test
    @DisplayName("T-04 unsupported content type returns 415 UNSUPPORTED_MEDIA_TYPE")
    void unsupportedMediaType() throws Exception {
        expectStandardBody(mockMvc.perform(post("/test/echo")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("hello")), "UNSUPPORTED_MEDIA_TYPE")
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    @DisplayName("T-04 unexpected exception returns 500 INTERNAL_ERROR without leaking its message")
    void unexpectedException() throws Exception {
        expectStandardBody(mockMvc.perform(get("/test/boom")), "INTERNAL_ERROR")
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Unexpected server error"));
    }

    @Test
    @DisplayName("T-04 other framework 4xx errors keep their status and are not turned into 500")
    void otherFrameworkClientErrorKeepsStatus() throws Exception {
        mockMvc.perform(get("/test/needs-param"))
                .andExpect(status().isBadRequest());
    }

    private static ResultActions expectStandardBody(ResultActions result, String code) throws Exception {
        return result
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.*", hasSize(2)));
    }

    @RestController
    static class TestController {

        record EchoRequest(String name) {
        }

        @PostMapping("/test/echo")
        EchoRequest echo(@RequestBody EchoRequest request) {
            return request;
        }

        @GetMapping("/test/boom")
        String boom() {
            throw new IllegalStateException("secret internal detail");
        }

        @GetMapping("/test/needs-param")
        String needsParam(@RequestParam String value) {
            return value;
        }
    }
}
