package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
import com.openframe.sdk.fleetmdm.model.HostEncryptionKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmClientEncryptionKeyTest {

    private static final String BASE_URL = "https://fleet.example.com";
    private static final String KEY = "123456-234567-345678-456789-567890-678901-789012-890123";
    private static final String KEY_ID = "{3F2A9C1D-7B44-4E1A-9D0C-2B8E61F05A77}";

    @Mock private HttpClient httpClient;
    @Mock private HttpResponse<String> httpResponse;

    @Test
    void getHostEncryptionKey_readsTheKeyAndWhenItWasStored() throws Exception {
        // setup
        stubResponse(200, "{\"host_id\":42,\"encryption_key\":{\"key\":\"" + KEY + "\",\"updated_at\":\"2026-10-14T10:20:00Z\"}}");

        // execution
        HostEncryptionKey key = client().getHostEncryptionKey(42L);

        // verifications
        HttpRequest request = sentRequest();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.uri()).hasToString(BASE_URL + "/api/v1/fleet/hosts/42/encryption_key");
        assertThat(key.key()).isEqualTo(KEY);
        assertThat(key.storedAt()).isEqualTo(Instant.parse("2026-10-14T10:20:00Z"));
        assertThat(key.keyProtectorId()).isNull();
        assertThat(key.toString()).doesNotContain(KEY).contains("key=<hidden>");
    }

    @Test
    void getHostEncryptionKey_withItsKeyId_readsTheKeyId() throws Exception {
        // setup
        stubResponse(200, "{\"host_id\":42,\"encryption_key\":{\"key\":\"" + KEY + "\",\"updated_at\":\"2026-10-14T10:20:00Z\","
                + "\"key_protector_id\":\"" + KEY_ID + "\"}}");

        // execution
        HostEncryptionKey key = client().getHostEncryptionKey(42L);

        // verifications
        assertThat(key.keyProtectorId()).isEqualTo(KEY_ID);
        assertThat(key.toString()).doesNotContain(KEY).contains(KEY_ID);
    }

    @Test
    void getHostEncryptionKey_noKeyOrForeignHost_throwsNotFound() throws Exception {
        // setup
        stubStatus(404);

        // execution / verifications
        assertThatThrownBy(() -> client().getHostEncryptionKey(42L))
                .isInstanceOfSatisfying(FleetMdmNotFoundException.class, e -> assertThat(e.getResponseBody()).isEmpty());
    }

    @Test
    void getHostEncryptionKey_refusedByFleet_keepsTheStatusAndReason() throws Exception {
        // setup
        String reason = "Windows MDM isn't turned on.";
        stubResponse(400, "{\"message\":\"Bad request\",\"errors\":[{\"name\":\"base\",\"reason\":\"" + reason + "\"}]}");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostEncryptionKey(42L))
                .isInstanceOfSatisfying(FleetMdmApiException.class, e -> {
                    assertThat(e).isNotInstanceOf(FleetMdmNotFoundException.class);
                    assertThat(e.getStatusCode()).isEqualTo(400);
                    assertThat(e.getReason()).isEqualTo(reason);
                    assertThat(e.getResponseBody()).isEmpty();
                    assertThat(e).hasMessage("read the disk encryption key of Fleet host 42 failed with HTTP 400");
                });
    }

    @Test
    void getHostEncryptionKey_redirect_isNotTakenForAKey() throws Exception {
        // setup
        stubResponse(302, "");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostEncryptionKey(42L))
                .isInstanceOfSatisfying(FleetMdmApiException.class, e -> assertThat(e.getStatusCode()).isEqualTo(302));
    }

    @Test
    void getHostEncryptionKey_multipleChoices_isNotTakenForAKey() throws Exception {
        // setup
        stubResponse(300, "");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostEncryptionKey(42L))
                .isInstanceOfSatisfying(FleetMdmApiException.class, e -> assertThat(e.getStatusCode()).isEqualTo(300));
    }

    @Test
    void getHostEncryptionKey_informationalAnswer_isNotTakenForAKey() throws Exception {
        // setup
        stubResponse(199, "");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostEncryptionKey(42L))
                .isInstanceOfSatisfying(FleetMdmApiException.class, e -> assertThat(e.getStatusCode()).isEqualTo(199));
    }

    @Test
    void getHostEncryptionKey_fleetServerError_keepsTheStatus() throws Exception {
        // setup
        stubResponse(502, "");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostEncryptionKey(42L))
                .isInstanceOfSatisfying(FleetMdmApiException.class, e -> assertThat(e.getStatusCode()).isEqualTo(502));
    }

    @Test
    void getHostEncryptionKey_answerWithoutTime_failsWithoutTheKeyInTheMessage() throws Exception {
        // setup
        stubResponse(200, "{\"host_id\":42,\"encryption_key\":{\"key\":\"" + KEY + "\"}}");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostEncryptionKey(42L))
                .isInstanceOf(FleetMdmException.class)
                .hasNoCause()
                .message().doesNotContain(KEY);
    }

    @Test
    void getHostEncryptionKey_unreadableJson_failsWithoutTheBodyInTheMessage() throws Exception {
        // setup
        stubResponse(200, "{\"encryption_key\":{\"key\":\"" + KEY + "\"");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostEncryptionKey(42L))
                .isInstanceOf(FleetMdmException.class)
                .hasNoCause()
                .message().doesNotContain(KEY);
    }

    private FleetMdmClient client() {
        return new FleetMdmClient(BASE_URL, "token", httpClient);
    }

    private void stubResponse(int status, String body) throws Exception {
        when(httpResponse.body()).thenReturn(body);
        stubStatus(status);
    }

    private void stubStatus(int status) throws Exception {
        when(httpResponse.statusCode()).thenReturn(status);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(httpResponse);
    }

    private HttpRequest sentRequest() throws Exception {
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(captor.capture(), any());
        return captor.getValue();
    }
}
