package com.kjhaveri.scheduler.api;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

// D-070: which container statuses get the standard body. ContainerErrorTest covers 400 through the real container.
class ContainerErrorReportValveTest {

    @ParameterizedTest(name = "T-111 a container status {0} is answered as {1}")
    @CsvSource({
            "400, REQUEST_REJECTED",
            "404, ENDPOINT_NOT_FOUND",
            "500, INTERNAL_ERROR",
            "503, INTERNAL_ERROR",
            // The client's request caused these, so they are never a 500 (D-027, D-070).
            "501, REQUEST_REJECTED",
            "505, REQUEST_REJECTED"})
    void mappedStatuses(int status, ApiErrorCode code) {
        assertThat(ContainerErrorReportValve.codeFor(status)).isEqualTo(code);
    }

    @ParameterizedTest(name = "T-111 a container status {0} is left to Tomcat")
    @ValueSource(ints = {200, 302, 401, 403, 405, 408, 413, 414, 415, 431})
    void otherStatusesLeftToTomcat(int status) {
        assertThat(ContainerErrorReportValve.codeFor(status)).isNull();
    }
}
