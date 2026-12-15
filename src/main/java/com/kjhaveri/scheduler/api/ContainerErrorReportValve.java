package com.kjhaveri.scheduler.api;

import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ErrorReportValve;
import org.apache.coyote.ActionCode;

import java.io.IOException;
import java.io.Writer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Writes the standard body for errors Tomcat raises itself, before Spring runs: an encoded {@code /}, {@code \} or NUL
 * in the path, a request line or headers over 8 KB, an unknown HTTP version or {@code Transfer-Encoding} (NFR-11,
 * D-070). Replaces Tomcat's HTML error page on the host. The last two are 505 and 501, answered as 400
 * {@code REQUEST_REJECTED}: a client error is never a 500 (D-027).
 * A response that already has a body (every error our code or {@code /error} answers) is left alone; a status
 * other than 400, 404 or 5xx keeps Tomcat's own page (D-070 lists them).
 */
public class ContainerErrorReportValve extends ErrorReportValve {

    @Override
    protected void report(Request request, Response response, Throwable throwable) {
        ApiErrorCode code = codeFor(response.getStatus());
        if (code == null) {
            super.report(request, response, throwable);
            return;
        }
        // The same guards as Tomcat's page: an error status set by sendError, nothing written yet.
        if (response.getContentWritten() > 0 || !response.setErrorReported()) {
            return;
        }
        AtomicBoolean ioAllowed = new AtomicBoolean(false);
        response.getCoyoteResponse().action(ActionCode.IS_IO_ALLOWED, ioAllowed);
        if (!ioAllowed.get()) {
            return;
        }
        try {
            response.setStatus(GlobalErrorHandler.statusFor(code).value());
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            Writer writer = response.getReporter();
            if (writer != null) {
                // The messages are fixed text with nothing to escape, so no JSON library is needed here.
                writer.write("{\"code\":\"" + code.name() + "\",\"message\":\"" + ApiErrorController.messageFor(code) + "\"}");
                response.finishResponse();
            }
        } catch (IOException | IllegalStateException e) {
            // The client has gone; there is no one to answer.
        }
    }

    /** {@code null}: not ours to answer, Tomcat's page stays. */
    static ApiErrorCode codeFor(int status) {
        if (status == 400 || ApiErrorController.isCausedByClient(status)) {
            return ApiErrorCode.REQUEST_REJECTED;
        }
        if (status == 404) {
            return ApiErrorCode.ENDPOINT_NOT_FOUND;
        }
        if (status >= 500 && status <= 599) {
            return ApiErrorCode.INTERNAL_ERROR;
        }
        return null;
    }
}
