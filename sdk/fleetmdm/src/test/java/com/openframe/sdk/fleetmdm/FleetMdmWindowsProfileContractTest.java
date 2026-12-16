package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import static java.net.HttpURLConnection.HTTP_CONFLICT;
import static java.net.HttpURLConnection.HTTP_CREATED;
import static java.net.HttpURLConnection.HTTP_NO_CONTENT;
import static java.net.HttpURLConnection.HTTP_OK;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FleetMdmWindowsProfileContractTest {

    private static final String PROFILE_ID = "w0062500b-e973-48a8-88d5-6d216b41111e";
    private static final String API_PATH = "/api/v1/fleet/openframe/windows_profiles";
    private static final String TENANT = "tenant-test";
    private HttpClient transport;
    private FleetMdmClient client;

    @BeforeEach
    void setUp() {
        transport = mock(HttpClient.class);
        client = new FleetMdmClient("https://fleet.test", "test-token", TENANT, transport);
    }

    @Test
    void createUsesPinnedTenantAndReturnsReservedProfileId() throws Exception {
        respond(HTTP_CREATED, """
                {"profile_uuid":"w0062500b-e973-48a8-88d5-6d216b41111e","name":"Settings"}
                """);

        assertEquals(PROFILE_ID, client.createWindowsProfile(PROFILE_ID, "Settings", "<Add/>", List.of(1L)).profileUuid());

        assertRequest("POST", API_PATH);
    }

    @Test
    void assignmentSendsTheGenerationWithAnEmptyHostList() throws Exception {
        // setup
        respond(HTTP_NO_CONTENT, "");

        // execution
        client.replaceWindowsProfileHosts(PROFILE_ID, List.of(), 13L);

        // verifications
        HttpRequest request = assertRequest("PUT", API_PATH + "/" + PROFILE_ID + "/hosts");
        var json = JsonMapper.builder().build().readTree(readBody(request));
        assertEquals(13L, json.path("assignment_generation").asLong());
        assertEquals("[]", json.path("host_ids").toString());
    }

    @Test
    void retryKeepsFleetConflictAndUsesOnlyOneHost() throws Exception {
        respond(HTTP_CONFLICT, """
                {"message":"The profile is already pending"}
                """);

        FleetMdmApiException failure = assertThrows(FleetMdmApiException.class,
                () -> client.retryWindowsProfile(PROFILE_ID, 41));

        assertEquals(HTTP_CONFLICT, failure.getStatusCode());
        assertRequest("POST", API_PATH + "/" + PROFILE_ID + "/hosts/41/resend");
    }

    @Test
    void decodesPerDeviceStatusAndFleetReason() throws Exception {
        respond(HTTP_OK, """
                {"hosts":[{"host_id":41,"host_uuid":"pc-ident","status":"failed","detail":"Windows returned 404"}]}
                """);

        FleetMdmClient.WindowsProfileHostStatus status = client.getWindowsProfileStatuses(PROFILE_ID).getFirst();

        assertEquals(41, status.hostId());
        assertEquals("failed", status.status());
        assertEquals("Windows returned 404", status.detail());
        assertRequest("GET", API_PATH + "/" + PROFILE_ID + "/status");
    }

    @Test
    void countsEnrolledHostsInOnePinnedRequest() throws Exception {
        respond(HTTP_OK, "{\"count\":2}");

        assertEquals(2, client.countEnrolledWindowsProfileHosts(List.of(19L, 23L, 47L)));

        assertRequest("POST", API_PATH + "/enrolled_host_count");
    }

    private HttpRequest assertRequest(String method, String path) throws Exception {
        ArgumentCaptor<HttpRequest> request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport).send(request.capture(), any());
        assertEquals(method, request.getValue().method());
        assertEquals(path, request.getValue().uri().getPath());
        assertEquals(TENANT, request.getValue().headers().firstValue("X-Tenant-Id").orElseThrow());
        return request.getValue();
    }

    private String readBody(HttpRequest request) throws Exception {
        var body = HttpResponse.BodySubscribers.ofString(UTF_8);
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                body.onSubscribe(subscription);
            }

            @Override
            public void onNext(ByteBuffer bytes) {
                body.onNext(List.of(bytes));
            }

            @Override
            public void onError(Throwable error) {
                body.onError(error);
            }

            @Override
            public void onComplete() {
                body.onComplete();
            }
        });
        return body.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @SuppressWarnings("unchecked")
    private void respond(int status, String body) throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        when(transport.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
    }
}
