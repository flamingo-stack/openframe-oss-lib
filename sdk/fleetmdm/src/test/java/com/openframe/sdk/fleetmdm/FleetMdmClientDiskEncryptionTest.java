package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmArgumentException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmClientDiskEncryptionTest {

    private static final String BASE_URL = "https://fleet.example.com";

    @Mock private HttpClient httpClient;
    @Mock private HttpResponse<String> httpResponse;

    @Test
    void replaceHostDiskEncryption_putsTheFullSetWithTheGenerationAndReturnsTheCounts() throws Exception {
        // setup
        stubResponse(200, "{\"hosts\":2,\"added\":1,\"lifted\":3}");

        // execution
        FleetMdmClient.DiskEncryptionHosts replaced = client().replaceHostDiskEncryption(List.of(7L, 9L), 4L);

        // verifications
        HttpRequest request = sentRequest();
        assertThat(replaced).isEqualTo(new FleetMdmClient.DiskEncryptionHosts(2L, 1L, 3L));
        assertThat(request.method()).isEqualTo("PUT");
        assertThat(request.uri()).hasToString(BASE_URL + "/api/v1/fleet/disk_encryption/hosts");
        assertThat(bodyOf(request)).isEqualTo("{\"host_ids\":[7,9],\"generation\":4}");
    }

    @Test
    void replaceHostDiskEncryption_noHostsAndALiftLimit_sendsBoth() throws Exception {
        // setup
        stubResponse(200, "{\"hosts\":0,\"added\":0,\"lifted\":2}");

        // execution
        FleetMdmClient.DiskEncryptionHosts replaced = client().replaceHostDiskEncryption(List.of(), 5L, 10L);

        // verifications
        assertThat(replaced).isEqualTo(new FleetMdmClient.DiskEncryptionHosts(0L, 0L, 2L));
        assertThat(bodyOf(sentRequest())).isEqualTo("{\"host_ids\":[],\"generation\":5,\"max_lift\":10}");
    }

    @Test
    void replaceHostDiskEncryption_answerWithoutACount_fails() throws Exception {
        // setup
        stubResponse(200, "{\"hosts\":2,\"added\":1}");

        // execution / verifications
        assertThatThrownBy(() -> client().replaceHostDiskEncryption(List.of(7L), 1L))
                .isInstanceOf(FleetMdmException.class)
                .hasMessageContaining("\"lifted\"");
    }

    @Test
    void replaceHostDiskEncryption_unreadableAnswer_failsWithFleetMdmException() throws Exception {
        // setup
        stubResponse(200, "not json");

        // execution / verifications
        assertThatThrownBy(() -> client().replaceHostDiskEncryption(List.of(7L), 1L))
                .isInstanceOf(FleetMdmException.class)
                .hasMessageContaining("unreadable JSON");
    }

    @Test
    void replaceHostDiskEncryption_staleGeneration_failsWithTheStatus() throws Exception {
        // setup
        stubResponse(409, "{\"message\":\"Windows disk encryption generation is stale\"}");

        // execution / verifications
        assertThatThrownBy(() -> client().replaceHostDiskEncryption(List.of(7L), 1L))
                .isInstanceOfSatisfying(FleetMdmApiException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(409));
    }

    @Test
    void replaceHostDiskEncryption_nullHosts_isRejectedWithoutACall() {
        // execution / verifications
        assertThatThrownBy(() -> client().replaceHostDiskEncryption(null, 1L))
                .isInstanceOf(FleetMdmArgumentException.class);
        verifyNoInteractions(httpClient);
    }

    @Test
    void replaceHostDiskEncryption_nullHostsWithALiftLimit_isRejectedWithoutACall() {
        // execution / verifications
        assertThatThrownBy(() -> client().replaceHostDiskEncryption(null, 1L, 10L))
                .isInstanceOf(FleetMdmArgumentException.class);
        verifyNoInteractions(httpClient);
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

    private static String bodyOf(HttpRequest request) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CompletableFuture<Void> done = new CompletableFuture<>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                out.writeBytes(bytes);
            }

            @Override
            public void onError(Throwable throwable) {
                done.completeExceptionally(throwable);
            }

            @Override
            public void onComplete() {
                done.complete(null);
            }
        });
        done.get();
        return out.toString(StandardCharsets.UTF_8);
    }
}
