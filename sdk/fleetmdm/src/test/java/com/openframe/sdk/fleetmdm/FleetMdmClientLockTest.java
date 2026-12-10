package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmClientLockTest {

    private static final String BASE_URL = "https://fleet.example.com";

    @Mock private HttpClient httpClient;
    @Mock private HttpResponse<String> httpResponse;

    @Test
    void lockHost_postsTheMessageToHostLockEndpoint() throws Exception {
        // setup
        stubStatus(200);

        // execution
        client().lockHost(42L, "Call +1 555 0142");

        // verifications
        HttpRequest request = sentRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.uri()).hasToString(BASE_URL + "/api/v1/fleet/hosts/42/lock");
        assertThat(bodyOf(request)).isEqualTo("{\"message\":\"Call +1 555 0142\"}");
    }

    @Test
    void lockHost_withoutMessage_postsAnEmptyObject() throws Exception {
        // setup
        stubStatus(200);

        // execution
        client().lockHost(42L, null);

        // verifications
        assertThat(bodyOf(sentRequest())).isEqualTo("{}");
    }

    @Test
    void lockHost_foreignOrMissingHost_throwsNotFound() throws Exception {
        // setup
        stubResponse(404, "{\"message\":\"Resource Not Found\"}");

        // execution / verifications
        assertThatThrownBy(() -> client().lockHost(42L, null)).isInstanceOf(FleetMdmNotFoundException.class);
    }

    @Test
    void lockHost_refusedByFleet_keepsTheReason() throws Exception {
        // setup
        String reason = "Lock needs BitLocker. Fleet has no recovery key it can read for this PC, so a locked PC couldn't"
                + " be started again.";
        stubResponse(422, "{\"message\":\"Validation Failed\",\"errors\":[{\"name\":\"host_id\",\"reason\":\"" + reason + "\"}]}");

        // execution / verifications
        assertThatThrownBy(() -> client().lockHost(42L, null))
                .isInstanceOfSatisfying(FleetMdmApiException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(422);
                    assertThat(e.getReason()).isEqualTo(reason);
                });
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
