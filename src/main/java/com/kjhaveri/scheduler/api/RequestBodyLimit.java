package com.kjhaveri.scheduler.api;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;

/**
 * Rejects a request body over 1 MB before Jackson reads it (NFR-7, D-039, D-067). Runs while Spring MVC reads the
 * body, so the error reaches {@link GlobalErrorHandler} like any other; a servlet filter's error would not (D-027).
 * Applies to every {@code @RequestBody}; Actuator reads no body.
 */
@ControllerAdvice
class RequestBodyLimit extends RequestBodyAdviceAdapter {

    /** 1 MB. A body of exactly this many bytes is allowed. */
    static final int MAX_BODY_BYTES = 1_048_576;

    @Override
    public boolean supports(MethodParameter parameter, Type targetType,
                            Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    /**
     * Rejects on {@code Content-Length} first, then reads at most one byte more than the limit, which also covers a
     * body sent without a length (chunked). Jackson then reads the bytes kept here.
     */
    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage input, MethodParameter parameter, Type targetType,
                                           Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
        if (input.getHeaders().getContentLength() > MAX_BODY_BYTES) {
            throw new RequestBodyTooLargeException();
        }
        byte[] body = input.getBody().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            throw new RequestBodyTooLargeException();
        }
        return new BufferedInput(input.getHeaders(), body);
    }

    private record BufferedInput(HttpHeaders headers, byte[] body) implements HttpInputMessage {

        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(body);
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }
}
