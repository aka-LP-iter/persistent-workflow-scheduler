package com.kjhaveri.scheduler.api;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-112, D-069: no Spring MVC error the finished API can raise gets Spring's default body, and {@code /error} answers
 * with the standard body. The Spring MVC exceptions judged unreachable are listed, each with its reason, in D-069.
 */
@SpringBootTest
@AutoConfigureMockMvc
class FrameworkGapTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-112 GET /error called directly is 404 ENDPOINT_NOT_FOUND with the standard body")
    void getErrorDirectly() throws Exception {
        mockMvc.perform(get("/error"))
                .andExpect(status().isNotFound())
                .andExpect(content().json("""
                        {"code": "ENDPOINT_NOT_FOUND", "message": "No endpoint for this method and path"}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("T-112 POST /error called directly is 404 ENDPOINT_NOT_FOUND with the standard body")
    void postErrorDirectly() throws Exception {
        mockMvc.perform(post("/error").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(content().json("""
                        {"code": "ENDPOINT_NOT_FOUND", "message": "No endpoint for this method and path"}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest(name = "T-112 a request forwarded to /error with status {0} gets {1} {2}")
    @CsvSource({
            "404, 404, ENDPOINT_NOT_FOUND",
            "405, 405, METHOD_NOT_ALLOWED",
            "415, 415, UNSUPPORTED_MEDIA_TYPE",
            "500, 500, INTERNAL_ERROR",
            "503, 500, INTERNAL_ERROR",
            "501, 400, REQUEST_REJECTED",
            "505, 400, REQUEST_REJECTED",
            "400, 400, REQUEST_REJECTED",
            "413, 400, REQUEST_REJECTED",
            "431, 400, REQUEST_REJECTED"})
    void forwardedErrors(int forwardedStatus, int expectedStatus, String expectedCode) throws Exception {
        expectStandardBody(mockMvc.perform(get("/error")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, forwardedStatus)), expectedCode)
                .andExpect(status().is(expectedStatus));
    }

    @Test
    @DisplayName("T-112 HttpRequestMethodNotSupportedException (PUT /claims) gets the standard body")
    void wrongMethod() throws Exception {
        expectStandardBody(mockMvc.perform(put("/claims").contentType(MediaType.APPLICATION_JSON).content("{}")),
                "METHOD_NOT_ALLOWED")
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    @DisplayName("T-112 HttpMediaTypeNotSupportedException (text/plain body) gets the standard body")
    void wrongContentType() throws Exception {
        expectStandardBody(mockMvc.perform(post("/claims").contentType(MediaType.TEXT_PLAIN).content("x")),
                "UNSUPPORTED_MEDIA_TYPE")
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    @DisplayName("T-112 HttpMessageNotReadableException (broken JSON) gets the standard body")
    void unreadableBody() throws Exception {
        expectStandardBody(mockMvc.perform(post("/claims").contentType(MediaType.APPLICATION_JSON).content("{")),
                "MALFORMED_REQUEST")
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("T-112 NoResourceFoundException (unknown path) gets the standard body")
    void unknownPath() throws Exception {
        expectStandardBody(mockMvc.perform(get("/no/such/path")), "ENDPOINT_NOT_FOUND")
                .andExpect(status().isNotFound());
    }

    private static ResultActions expectStandardBody(ResultActions result, String code) throws Exception {
        return result
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.*", hasSize(2)));
    }
}
