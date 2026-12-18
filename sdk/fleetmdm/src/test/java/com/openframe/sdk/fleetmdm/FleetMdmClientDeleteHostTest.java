package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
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
class FleetMdmClientDeleteHostTest {

    @Mock private HttpClient httpClient;
    @Mock private HttpResponse<String> httpResponse;

    @Test
    void deleteHost_sendsDeleteToTheHostAndReportsItDeleted() throws Exception {
        // setup
        stubStatus(200);
        FleetMdmClient client = new FleetMdmClient("https://fleet.example.com", "token", httpClient);

        // execution
        boolean deleted = client.deleteHost(42L);

        // verifications
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(captor.capture(), any());
        HttpRequest request = captor.getValue();
        assertThat(deleted).isTrue();
        assertThat(request.method()).isEqualTo("DELETE");
        assertThat(request.uri()).hasToString("https://fleet.example.com/api/v1/fleet/hosts/42");
    }

    @Test
    void deleteHost_missingOrForeignHost_reportsNothingDeleted() throws Exception {
        // setup
        stubStatus(404);
        FleetMdmClient client = new FleetMdmClient("https://fleet.example.com", "token", httpClient);

        // execution
        boolean deleted = client.deleteHost(42L);

        // verifications
        assertThat(deleted).isFalse();
    }

    @Test
    void deleteHost_refusedByFleet_throwsWithTheStatus() throws Exception {
        // setup
        when(httpResponse.body()).thenReturn("{\"message\":\"forbidden\"}");
        stubStatus(403);
        FleetMdmClient client = new FleetMdmClient("https://fleet.example.com", "token", httpClient);

        // execution / verifications
        assertThatThrownBy(() -> client.deleteHost(42L))
                .isInstanceOfSatisfying(FleetMdmApiException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(403));
    }

    private void stubStatus(int status) throws Exception {
        when(httpResponse.statusCode()).thenReturn(status);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(httpResponse);
    }
}
