package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmArgumentException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
import com.openframe.sdk.fleetmdm.model.HostEncryptionKey;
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
import java.time.Instant;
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
class FleetMdmClientLockAndEncryptionTest {

    private static final String BASE_URL = "https://fleet.example.com";
    private static final String KEY = "123456-234567-345678-456789-567890-678901-789012-890123";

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
        assertThat(key.toString()).doesNotContain(KEY).contains("key=<hidden>");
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
