package com.kjhaveri.scheduler.api;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Answers {@code /error} with the standard body (NFR-11, D-069). The servlet container forwards here for errors raised
 * outside Spring MVC, and a client can call it directly. Being an {@link ErrorController} bean, it replaces Boot's
 * {@code BasicErrorController}, which would answer with Spring's own body.
 */
@RestController
class ApiErrorController implements ErrorController {

    static final String REQUEST_REJECTED_MESSAGE = "The server rejected the request before it reached the API";

    /** Boot's default error path ({@code server.error.path} is not set). */
    @RequestMapping("/error")
    ResponseEntity<ErrorResponse> error(HttpServletRequest request) {
        ApiErrorCode code = codeFor(request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE));
        HttpStatus status = GlobalErrorHandler.statusFor(code);
        return ResponseEntity.status(status).body(ErrorResponse.of(code.name(), messageFor(code)));
    }

    /** No status means a client called {@code /error} itself, which is no endpoint of the API. */
    static ApiErrorCode codeFor(Object forwardedStatus) {
        if (!(forwardedStatus instanceof Integer status) || status == 404) {
            return ApiErrorCode.ENDPOINT_NOT_FOUND;
        }
        if (status == 405) {
            return ApiErrorCode.METHOD_NOT_ALLOWED;
        }
        if (status == 415) {
            return ApiErrorCode.UNSUPPORTED_MEDIA_TYPE;
        }
        if (status >= 500 && !isCausedByClient(status)) {
            return ApiErrorCode.INTERNAL_ERROR;
        }
        return ApiErrorCode.REQUEST_REJECTED;
    }

    /**
     * 501 (an unknown {@code Transfer-Encoding}) and 505 (an unknown HTTP version) are 5xx only by HTTP's numbering:
     * the client's request caused them, and a client error is never reported as a 500 (D-027, D-070).
     */
    static boolean isCausedByClient(int status) {
        return status == 501 || status == 505;
    }

    /** Fixed messages: the forwarded request's own values are never echoed (D-046, D-068). */
    static String messageFor(ApiErrorCode code) {
        return switch (code) {
            case ENDPOINT_NOT_FOUND -> GlobalErrorHandler.ENDPOINT_NOT_FOUND_MESSAGE;
            case METHOD_NOT_ALLOWED -> GlobalErrorHandler.METHOD_NOT_ALLOWED_MESSAGE;
            case UNSUPPORTED_MEDIA_TYPE -> GlobalErrorHandler.UNSUPPORTED_MEDIA_TYPE_MESSAGE;
            case INTERNAL_ERROR -> GlobalErrorHandler.INTERNAL_ERROR_MESSAGE;
            default -> REQUEST_REJECTED_MESSAGE;
        };
    }
}
