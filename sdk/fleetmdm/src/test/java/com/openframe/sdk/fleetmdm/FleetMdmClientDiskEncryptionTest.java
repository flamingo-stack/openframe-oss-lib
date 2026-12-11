package com.openframe.sdk.fleetmdm;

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
    void requireHostDiskEncryption_postsTheHostIdsAndReturnsTheAppliedCount() throws Exception {
        // setup
        stubResponse(200, "{\"hosts\":2}");

        // execution
        long applied = client().requireHostDiskEncryption(List.of(7L, 9L));

        // verifications
        HttpRequest request = sentRequest();
        assertThat(applied).isEqualTo(2L);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.uri()).hasToString(BASE_URL + "/api/v1/fleet/disk_encryption/hosts");
        assertThat(bodyOf(request)).isEqualTo("{\"host_ids\":[7,9]}");
    }

    @Test
    void liftHostDiskEncryption_deletesWithTheHostIds() throws Exception {
        // setup
        stubResponse(200, "{\"hosts\":1}");

        // execution
        long applied = client().liftHostDiskEncryption(List.of(7L));

        // verifications
        HttpRequest request = sentRequest();
        assertThat(applied).isEqualTo(1L);
        assertThat(request.method()).isEqualTo("DELETE");
        assertThat(bodyOf(request)).isEqualTo("{\"host_ids\":[7]}");
    }

    @Test
    void requireHostDiskEncryption_answerWithoutCount_fails() throws Exception {
        // setup
        stubResponse(200, "{}");

        // execution / verifications
        assertThatThrownBy(() -> client().requireHostDiskEncryption(List.of(7L))).isInstanceOf(FleetMdmException.class);
    }

    @Test
    void requireHostDiskEncryption_unreadableAnswer_failsWithFleetMdmException() throws Exception {
        // setup
        stubResponse(200, "not json");

        // execution / verifications
        assertThatThrownBy(() -> client().requireHostDiskEncryption(List.of(7L)))
                .isInstanceOf(FleetMdmException.class)
                .hasMessageContaining("unreadable JSON");
    }

    @Test
    void requireHostDiskEncryption_noHosts_isRejectedWithoutACall() {
        // execution / verifications
        assertThatThrownBy(() -> client().requireHostDiskEncryption(List.of()))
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
