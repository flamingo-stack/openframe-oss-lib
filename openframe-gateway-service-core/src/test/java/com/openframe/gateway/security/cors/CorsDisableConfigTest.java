package com.openframe.gateway.security.cors;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.WebHandler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN;
import static org.springframework.http.HttpHeaders.CONTENT_DISPOSITION;
import static org.springframework.http.HttpHeaders.ORIGIN;

class CorsDisableConfigTest {

    private static final String DESKTOP_ORIGIN = "tauri://localhost";
    private static final String TENANT_URL = "https://tenant.openframe.test";
    private static final String REPORT_PATH = "/api/v1/incidents/incident-1/insurance-report";
    private static final String REPORT_ID_HEADER = "X-Incident-Report-Id";
    private static final String SNAPSHOT_ID = "report-snapshot-1";
    private static final String REPORT_FILENAME = "incident-report.pdf";

    @ParameterizedTest
    @CsvSource({
            "GET, " + REPORT_PATH + ", inline",
            "POST, " + REPORT_PATH + "/" + SNAPSHOT_ID + "/download, attachment"
    })
    void filter_desktopRequestsIncidentPdf_exposesReportHeaders(String method, String path, String dispositionType) {
        // setup
        ContentDisposition disposition = ContentDisposition.builder(dispositionType).filename(REPORT_FILENAME).build();
        HttpHeaders reportHeaders = new HttpHeaders();
        reportHeaders.set(REPORT_ID_HEADER, SNAPSHOT_ID);
        reportHeaders.setContentDisposition(disposition);
        WebHandler reportHandler = exchange -> {
            exchange.getResponse().getHeaders().addAll(reportHeaders);
            return exchange.getResponse().setComplete();
        };
        WebTestClient client = WebTestClient.bindToWebHandler(reportHandler)
                .webFilter(new CorsDisableConfig().disabledCorsWebFilter())
                .build();

        // execution
        WebTestClient.ResponseSpec response = client.method(HttpMethod.valueOf(method)).uri(TENANT_URL + path)
                .header(ORIGIN, DESKTOP_ORIGIN)
                .exchange();

        // verifications
        response.expectStatus().isOk()
                .expectHeader().valueEquals(ACCESS_CONTROL_ALLOW_ORIGIN, DESKTOP_ORIGIN)
                .expectHeader().valueEquals(ACCESS_CONTROL_ALLOW_CREDENTIALS, Boolean.TRUE.toString())
                .expectHeader().valueEquals(REPORT_ID_HEADER, SNAPSHOT_ID)
                .expectHeader().valueEquals(CONTENT_DISPOSITION, disposition.toString());
        assertThat(response.returnResult(Void.class).getResponseHeaders().getAccessControlExposeHeaders())
                .contains(REPORT_ID_HEADER, CONTENT_DISPOSITION);
    }
}
