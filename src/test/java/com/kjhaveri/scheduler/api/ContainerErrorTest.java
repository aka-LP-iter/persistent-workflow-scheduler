package com.kjhaveri.scheduler.api;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.ByteArrayInputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Through the real servlet container, not MockMvc: requests Tomcat rejects before Spring runs (T-111, D-070), the body
 * limit over a real connection (T-105, D-067) and {@code /error} (T-112, D-069). The JDK client sends {@code %2F} and
 * {@code %5C} unchanged. Every answer must be the standard JSON body, never Tomcat's HTML page.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContainerErrorTest {

    private static HttpClient client;

    @LocalServerPort
    private int port;

    @BeforeAll
    static void createClient() {
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterAll
    static void closeClient() {
        client.close();
    }

    @ParameterizedTest(name = "T-111 GET {0} through Tomcat is 400 REQUEST_REJECTED with the standard JSON body")
    @ValueSource(strings = {"/workflows/a%2Fb", "/workflows/a%2fb", "/workflows/a%5Cb", "/workflows/a%00b"})
    void encodedSeparatorsAndNul(String path) throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri(path)).GET());

        assertStandardBody(response, 400, "REQUEST_REJECTED");
    }

    @Test
    @DisplayName("T-111 a request line over Tomcat's 8 KB header limit is 400 REQUEST_REJECTED with the standard JSON body")
    void requestLineTooLong() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/" + "x".repeat(10_000))).GET());

        assertStandardBody(response, 400, "REQUEST_REJECTED");
    }

    @ParameterizedTest(name = "T-111 a request Tomcat answers with a 5xx of the client's making ({0}) is 400 REQUEST_REJECTED, never a 500")
    @ValueSource(strings = {
            "GET /runs/x HTTP/9.9\r\nHost: localhost\r\nConnection: close\r\n\r\n",
            "POST /claims HTTP/1.1\r\nHost: localhost\r\nTransfer-Encoding: foo\r\nConnection: close\r\n\r\n"})
    void clientCausedServerStatuses(String rawRequest) throws Exception {
        String response = sendRaw(rawRequest);

        String statusLine = response.substring(0, response.indexOf("\r\n"));
        String headers = response.substring(0, response.indexOf("\r\n\r\n")).toLowerCase(Locale.ROOT);
        String body = response.substring(response.indexOf("\r\n\r\n") + 4);
        assertThat(statusLine).as("status line, response: %s", response).startsWith("HTTP/1.1 400");
        assertThat(headers).contains("content-type: application/json");
        assertThat(body).startsWith("{\"code\":\"REQUEST_REJECTED\",\"message\":\"");
    }

    @Test
    @DisplayName("T-105 through Tomcat: a 1.5 MB body with Content-Length is 400 BODY_TOO_LARGE")
    void oversizedBodyWithLength() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/workflows"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(oversizedBody())));

        assertStandardBody(response, 400, "BODY_TOO_LARGE");
    }

    @Test
    @DisplayName("T-105 through Tomcat: a 1.5 MB chunked body (no Content-Length) is 400 BODY_TOO_LARGE")
    void oversizedChunkedBody() throws Exception {
        byte[] body = oversizedBody();
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/workflows"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))));

        assertStandardBody(response, 400, "BODY_TOO_LARGE");
    }

    @Test
    @DisplayName("T-112 through Tomcat: GET /error is 404 ENDPOINT_NOT_FOUND with the standard JSON body")
    void errorPathThroughTomcat() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/error")).GET());

        assertStandardBody(response, 404, "ENDPOINT_NOT_FOUND");
    }

    @ParameterizedTest(name = "T-112 through Tomcat: a 1.3 MB multipart body to {0} is 415 UNSUPPORTED_MEDIA_TYPE, not an empty 413")
    @ValueSource(strings = {"/claims", "/workflows"})
    void multipartIsNotParsed(String path) throws Exception {
        // Multipart parsing is off (D-069): the API only reads JSON, and the multipart size check answered 413 with no body.
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "multipart/form-data; boundary=B")
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody(1_300_000))));

        assertStandardBody(response, 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /** For requests the JDK client refuses to build, such as an unknown HTTP version. Reads until the server closes. */
    private String sendRaw(String rawRequest) throws Exception {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(rawRequest.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static void assertStandardBody(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as("status, body: %s", response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        assertThat(response.body()).startsWith("{\"code\":\"" + code + "\",\"message\":\"");
    }

    /** One file part of {@code fileBytes} bytes. */
    private static byte[] multipartBody(int fileBytes) {
        byte[] head = ("--B\r\nContent-Disposition: form-data; name=\"f\"; filename=\"f.txt\"\r\n"
                + "Content-Type: text/plain\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] tail = "\r\n--B--\r\n".getBytes(StandardCharsets.US_ASCII);
        byte[] body = new byte[head.length + fileBytes + tail.length];
        Arrays.fill(body, (byte) 'a');
        System.arraycopy(head, 0, body, 0, head.length);
        System.arraycopy(tail, 0, body, head.length + fileBytes, tail.length);
        return body;
    }

    /** 1.5 MB: over our 1 MB limit, under Tomcat's 2 MB max-swallow-size, so the 400 is read reliably. */
    private static byte[] oversizedBody() {
        byte[] start = "{\"workflowName\": \"container-big\", \"steps\": []}".getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[1_572_864];
        Arrays.fill(body, (byte) ' ');
        System.arraycopy(start, 0, body, 0, start.length);
        return body;
    }
}
