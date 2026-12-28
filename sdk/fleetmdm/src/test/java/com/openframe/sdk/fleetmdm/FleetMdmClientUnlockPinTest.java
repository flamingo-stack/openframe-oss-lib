package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
import com.openframe.sdk.fleetmdm.model.HostUnlockPin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmClientUnlockPinTest {

    private static final String BASE_URL = "https://fleet.example.com";
    private static final String PIN = "012345";

    @Mock private HttpClient httpClient;
    @Mock private HttpResponse<String> httpResponse;

    @Test
    void getHostUnlockPin_postsToHostUnlockEndpointAndReadsThePin() throws Exception {
        // setup
        stubResponse(200, "{\"host_id\":42,\"unlock_pin\":\"" + PIN + "\",\"device_status\":\"locked\",\"pending_action\":\"\"}");

        // execution
        HostUnlockPin unlockPin = client().getHostUnlockPin(42L);

        // verifications
        HttpRequest request = sentRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.uri()).hasToString(BASE_URL + "/api/v1/fleet/hosts/42/unlock");
        assertThat(unlockPin.getHostId()).isEqualTo(42L);
        assertThat(unlockPin.getPin()).isEqualTo(PIN);
        assertThat(unlockPin.toString()).doesNotContain(PIN);
    }

    @Test
    void getHostUnlockPin_foreignOrMissingHost_throwsNotFound() throws Exception {
        // setup
        stubStatus(404);

        // execution / verifications
        assertThatThrownBy(() -> client().getHostUnlockPin(42L))
                .isInstanceOfSatisfying(FleetMdmNotFoundException.class, e -> assertThat(e.getResponseBody()).isEmpty());
    }

    @Test
    void getHostUnlockPin_macNotLocked_keepsTheStatusAndReasonWithoutTheBody() throws Exception {
        // setup
        String reason = "Host is not locked.";
        stubResponse(422, "{\"message\":\"Validation Failed\",\"errors\":[{\"name\":\"host_id\",\"reason\":\"" + reason + "\"}]}");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostUnlockPin(42L))
                .isInstanceOfSatisfying(FleetMdmApiException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(422);
                    assertThat(e.getReason()).isEqualTo(reason);
                    assertThat(e.getResponseBody()).isEmpty();
                    assertThat(e).hasMessage("read the unlock PIN of Fleet host 42 failed with HTTP 422");
                });
    }

    @Test
    void getHostUnlockPin_answerWithoutPin_fails() throws Exception {
        // setup
        stubResponse(200, "{\"host_id\":42,\"device_status\":\"unlocked\"}");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostUnlockPin(42L))
                .isInstanceOf(FleetMdmException.class)
                .hasMessage("Fleet answered without the unlock PIN of host 42");
    }

    @Test
    void getHostUnlockPin_unreadableJson_failsWithoutTheBodyInTheMessage() throws Exception {
        // setup
        stubResponse(200, "{\"unlock_pin\":\"" + PIN + "\"");

        // execution / verifications
        assertThatThrownBy(() -> client().getHostUnlockPin(42L))
                .isInstanceOf(FleetMdmException.class)
                .hasNoCause()
                .message().doesNotContain(PIN);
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
