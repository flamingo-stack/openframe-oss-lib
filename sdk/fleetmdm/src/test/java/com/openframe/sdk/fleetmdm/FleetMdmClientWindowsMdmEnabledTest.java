package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class FleetMdmClientWindowsMdmEnabledTest {

    private static final String BASE_URL = "https://fleet.example.com";

    @Mock private HttpClient httpClient;
    @Mock private HttpResponse<String> httpResponse;

    @Test
    void isWindowsMdmEnabled_onInTheTenantConfig_readsTheConfigAndAnswersTrue() throws Exception {
        // setup
        stubResponse(200, "{\"org_info\":{\"org_name\":\"\"},\"mdm\":{\"enabled_and_configured\":false,"
                + "\"windows_enabled_and_configured\":true,\"windows_server_url\":\"https://tenant.example.com/mdm\"}}");

        // execution
        boolean enabled = client().isWindowsMdmEnabled();

        // verifications
        HttpRequest request = sentRequest();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.uri()).hasToString(BASE_URL + "/api/latest/fleet/config");
        assertThat(enabled).isTrue();
    }

    @Test
    void isWindowsMdmEnabled_offInTheTenantConfig_answersFalse() throws Exception {
        // setup
        stubResponse(200, "{\"mdm\":{\"enabled_and_configured\":true,\"windows_enabled_and_configured\":false}}");

        // execution / verifications
        assertThat(client().isWindowsMdmEnabled()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"mdm\":{}}", "{\"mdm\":{\"windows_enabled_and_configured\":\"true\"}}",
            "{\"mdm\":{\"windows_enabled_and_configured\":null}}"})
    void isWindowsMdmEnabled_withoutABooleanFlag_throws(String body) throws Exception {
        // setup
        stubResponse(200, body);

        // execution / verifications
        assertThatThrownBy(() -> client().isWindowsMdmEnabled())
                .isExactlyInstanceOf(FleetMdmException.class)
                .hasMessage("Fleet answered its config without \"mdm.windows_enabled_and_configured\"");
    }

    @Test
    void isWindowsMdmEnabled_unreadableJson_throws() throws Exception {
        // setup
        stubResponse(200, "<html>");

        // execution / verifications
        assertThatThrownBy(() -> client().isWindowsMdmEnabled())
                .isExactlyInstanceOf(FleetMdmException.class)
                .hasMessage("Fleet answered its config with unreadable JSON");
    }

    @Test
    void isWindowsMdmEnabled_refusedByFleet_keepsTheStatus() throws Exception {
        // setup
        stubResponse(403, "{\"message\":\"forbidden\"}");

        // execution / verifications
        assertThatThrownBy(() -> client().isWindowsMdmEnabled())
                .isInstanceOfSatisfying(FleetMdmApiException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(403);
                    assertThat(e).hasMessageStartingWith("read whether Windows MDM is on in Fleet failed with HTTP 403");
                });
    }

    private FleetMdmClient client() {
        return new FleetMdmClient(BASE_URL, "token", httpClient);
    }

    private void stubResponse(int status, String body) throws Exception {
        when(httpResponse.body()).thenReturn(body);
        when(httpResponse.statusCode()).thenReturn(status);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(httpResponse);
    }

    private HttpRequest sentRequest() throws Exception {
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(captor.capture(), any(HttpResponse.BodyHandler.class));
        return captor.getValue();
    }
}
