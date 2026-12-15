package com.kjhaveri.scheduler.api;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// D-027: errors raised by the framework, not by our code, still use the standard body.
@WebMvcTest(controllers = FrameworkErrorTest.TestController.class)
@Import({GlobalErrorHandler.class, FrameworkErrorTest.TestController.class})
class FrameworkErrorTest {

    private final Logger handlerLogger = (Logger) LoggerFactory.getLogger(GlobalErrorHandler.class);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void captureHandlerLog() {
        logged.start();
        handlerLogger.addAppender(logged);
    }

    @AfterEach
    void releaseHandlerLog() {
        handlerLogger.detachAppender(logged);
    }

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
    @DisplayName("T-110 a wrong method gets a fixed message: the client's method is never echoed (D-068)")
    void wrongMethodIsNotEchoed() throws Exception {
        expectStandardBody(mockMvc.perform(request(HttpMethod.valueOf("FOO%"), "/test/echo")), "METHOD_NOT_ALLOWED")
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.message").value("The method is not supported for this endpoint"));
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

    @Test
    @DisplayName("T-110 an unexpected exception logs one unexpected_error line with the request method and path (D-068)")
    void unexpectedErrorLogsMethodAndPath() throws Exception {
        mockMvc.perform(get("/test/boom")).andExpect(status().isInternalServerError());

        assertThat(errorLines()).containsExactly("event=unexpected_error method=GET path=/test/boom");
        assertThat(logged.list.getFirst().getThrowableProxy()).as("stack trace kept in the log").isNotNull();
    }

    @Test
    @DisplayName("T-110 a raw line break in the request path is escaped in the unexpected_error line (D-045, D-068)")
    void unexpectedErrorEscapesPath() throws Exception {
        // Only MockMvc can send this: Tomcat rejects a raw line break. It guards the log against another container or proxy.
        mockMvc.perform(get("/test/boom/x").with(request -> {
                    request.setRequestURI("/test/boom/a\nevent=fake\rb");
                    return request;
                }))
                .andExpect(status().isInternalServerError());

        assertThat(errorLines()).containsExactly("event=unexpected_error method=GET path=/test/boom/a\\nevent=fake\\rb");
    }

    @Test
    @DisplayName("T-110 an unknown path of 5,000 characters gets 404 ENDPOINT_NOT_FOUND with a fixed message (D-068)")
    void longUnknownPathIsNotEchoed() throws Exception {
        String path = "/" + "x".repeat(4_999);

        expectStandardBody(mockMvc.perform(get(path)), "ENDPOINT_NOT_FOUND")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No endpoint for this method and path"));
    }

    private List<String> errorLines() {
        return logged.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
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

        @GetMapping("/test/boom/{*rest}")
        String boomUnder(@PathVariable String rest) {
            throw new IllegalStateException("secret internal detail");
        }

        @GetMapping("/test/needs-param")
        String needsParam(@RequestParam String value) {
            return value;
        }
    }
}
