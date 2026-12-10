package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.model.Host;
import com.openframe.sdk.fleetmdm.model.HostMdm;
import com.openframe.sdk.fleetmdm.model.HostSearchRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmClientHostMdmTest {

    private static final String BASE_URL = "https://fleet.example.com";

    @Mock private HttpClient httpClient;
    @Mock private HttpResponse<String> httpResponse;

    @Test
    void searchHosts_hostsWithTheirMdmBlock_readsEnrollmentNameAndFleetConnection() throws Exception {
        // setup
        stubResponse("""
                {"hosts":[
                  {"id":7,"platform":"windows","os_version":"Windows 11 Pro 23H2",
                   "mdm":{"enrollment_status":"On (manual)","server_url":"https://fleet.example.com/api/mdm/microsoft/discovery",
                          "name":"Fleet","connected_to_fleet":true,"encryption_key_available":false}},
                  {"id":8,"platform":"windows",
                   "mdm":{"enrollment_status":"On (automatic)","name":"Microsoft Intune","connected_to_fleet":false}},
                  {"id":9,"platform":"windows","mdm":{"enrollment_status":"Off","connected_to_fleet":null}}
                ]}""");
        HostSearchRequest page = new HostSearchRequest(null, 2, 100);
        page.setOrderKey("id");

        // execution
        List<Host> hosts = client().searchHosts(page);

        // verifications
        assertThat(sentRequest().uri()).hasToString(BASE_URL + "/api/v1/fleet/hosts?page=2&per_page=100&order_key=id");
        HostMdm ours = hosts.get(0).getMdm();
        assertThat(ours.isEnrolled()).isTrue();
        assertThat(ours.isConnectedToFleet()).isTrue();
        assertThat(ours.getName()).isEqualTo("Fleet");
        HostMdm intune = hosts.get(1).getMdm();
        assertThat(intune.isEnrolled()).isTrue();
        assertThat(intune.isConnectedToFleet()).isFalse();
        assertThat(intune.getName()).isEqualTo("Microsoft Intune");
        HostMdm off = hosts.get(2).getMdm();
        assertThat(off.isEnrolled()).isFalse();
        assertThat(off.isPending()).isFalse();
        assertThat(off.isConnectedToFleet()).isFalse();
    }

    @Test
    void hostMdm_pendingStatus_isPendingAndNotEnrolled() {
        // setup
        HostMdm mdm = HostMdm.builder().enrollmentStatus("Pending").build();

        // execution / verifications
        assertThat(mdm.isPending()).isTrue();
        assertThat(mdm.isEnrolled()).isFalse();
    }

    private FleetMdmClient client() {
        return new FleetMdmClient(BASE_URL, "token", httpClient);
    }

    private void stubResponse(String body) throws Exception {
        when(httpResponse.body()).thenReturn(body);
        when(httpResponse.statusCode()).thenReturn(200);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(httpResponse);
    }

    private HttpRequest sentRequest() throws Exception {
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(captor.capture(), any());
        return captor.getValue();
    }
}
