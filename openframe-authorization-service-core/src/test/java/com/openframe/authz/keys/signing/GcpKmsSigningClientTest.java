package com.openframe.authz.keys.signing;

import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import com.google.api.services.cloudkms.v1.CloudKMS;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GcpKmsSigningClientTest {

    private static final String KEY = "projects/p/locations/l/keyRings/signing/cryptoKeys/acme";
    private static final String VERSION = KEY + "/cryptoKeyVersions/3";

    private final List<String> calls = new ArrayList<>();
    private final Deque<MockLowLevelHttpResponse> responses = new ArrayDeque<>();

    private final MockHttpTransport transport = new MockHttpTransport() {
        @Override
        public LowLevelHttpRequest buildRequest(String method, String url) {
            return new MockLowLevelHttpRequest(url) {
                @Override
                public LowLevelHttpResponse execute() throws IOException {
                    String body = getContentAsString();
                    calls.add(method + " " + url.replaceFirst("^https://[^/]+/v1/", "")
                            + (body.isEmpty() ? "" : " " + body));
                    return responses.removeFirst();
                }
            };
        }
    };

    private final GcpKmsSigningClient client = new GcpKmsSigningClient(
            new CloudKMS.Builder(transport, GsonFactory.getDefaultInstance(), null).setApplicationName("test").build());

    @Test
    void createVersionWaitsUntilTheVersionIsEnabled() {
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        respond(enabled("RSA_SIGN_PKCS1_2048_SHA256"));

        long started = System.nanoTime();
        String version = client.createVersion(KEY);
        long waitedMillis = (System.nanoTime() - started) / 1_000_000;

        assertThat(version).isEqualTo(VERSION);
        assertThat(calls).hasSize(3);
        assertThat(calls.getFirst()).startsWith("POST " + KEY + "/cryptoKeyVersions");
        assertThat(calls.subList(1, 3)).allMatch(call -> call.startsWith("GET " + VERSION));
        // a pause between the two polls: KMS is not asked in a busy loop
        assertThat(waitedMillis).isGreaterThanOrEqualTo(500);
    }

    @Test
    void thePauseBetweenPollsDoublesUpToTwoSeconds() {
        assertThat(GcpKmsSigningClient.nextPause(Duration.ofMillis(500))).isEqualTo(Duration.ofSeconds(1));
        assertThat(GcpKmsSigningClient.nextPause(Duration.ofSeconds(1))).isEqualTo(Duration.ofSeconds(2));
        assertThat(GcpKmsSigningClient.nextPause(Duration.ofSeconds(2))).isEqualTo(Duration.ofSeconds(2));
        assertThat(GcpKmsSigningClient.nextPause(Duration.ofMillis(1500))).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void aSlowGenerationIsPolledLessOftenEachTime() {
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        respond(enabled("RSA_SIGN_PKCS1_2048_SHA256"));

        long started = System.nanoTime();
        client.createVersion(KEY);
        long waitedMillis = (System.nanoTime() - started) / 1_000_000;

        assertThat(calls).hasSize(4);
        // 500 ms, then 1 s: three reads, not the dozen a fixed quarter-second poll would make
        assertThat(waitedMillis).isGreaterThanOrEqualTo(1500).isLessThan(3500);
    }

    @Test
    void aVersionOfAnotherAlgorithmIsDisabledAndRefused() {
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        respond(enabled("RSA_SIGN_PSS_2048_SHA256"));
        respond("{}");

        assertThatThrownBy(() -> client.createVersion(KEY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RSA_SIGN_PSS_2048_SHA256")
                .hasMessageContaining("RSA_SIGN_PKCS1_2048_SHA256");
        assertThat(calls.getLast()).startsWith("PATCH " + VERSION + "?updateMask=state").contains("DISABLED");
    }

    @Test
    void anInterruptedWaitKeepsTheInterruptFlag() {
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> client.createVersion(KEY)).isInstanceOf(UncheckedIOException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aVersionThatCannotBeAwaitedIsDisabledNotLeftEnabled() {
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        responses.add(error(503));
        respond("{}");

        assertThatThrownBy(() -> client.createVersion(KEY))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining(VERSION);
        assertThat(calls.getLast()).startsWith("PATCH " + VERSION + "?updateMask=state").contains("DISABLED");
    }

    @Test
    void aFailedDisableOfAnAbandonedVersionKeepsTheOriginalError() {
        respond("{\"name\":\"" + VERSION + "\",\"state\":\"PENDING_GENERATION\"}");
        responses.add(error(503));
        responses.add(error(400));

        assertThatThrownBy(() -> client.createVersion(KEY))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining("did not become usable");
        assertThat(calls).hasSize(3);
    }

    @Test
    void publicKeyPemReturnsThePemOfTheVersion() {
        respond("{\"pem\":\"-----BEGIN PUBLIC KEY-----\\nabc\\n-----END PUBLIC KEY-----\\n\"}");

        assertThat(client.publicKeyPem(VERSION)).startsWith("-----BEGIN PUBLIC KEY-----").contains("abc");
        assertThat(calls).containsExactly("GET " + VERSION + "/publicKey");
    }

    @Test
    void signSendsTheSha256DigestAndReturnsTheSignature() {
        byte[] digest = new byte[32];
        digest[0] = 7;
        respond("{\"signature\":\"" + Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}) + "\"}");

        byte[] signature = client.sign(VERSION, digest);

        assertThat(signature).containsExactly(1, 2, 3);
        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call).startsWith("POST " + VERSION + ":asymmetricSign");
            assertThat(call).contains(Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 8));
        });
    }

    @Test
    void disableVersionPatchesOnlyTheState() {
        respond("{}");

        client.disableVersion(VERSION);

        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call).startsWith("PATCH " + VERSION + "?updateMask=state");
            assertThat(call).contains("\"state\":\"DISABLED\"");
        });
    }

    @Test
    void aKmsErrorIsRaisedAsUncheckedIoNamingTheVersion() {
        MockLowLevelHttpResponse error = new MockLowLevelHttpResponse().setStatusCode(503)
                .setContentType("application/json").setContent("{\"error\":{\"code\":503,\"message\":\"down\"}}");
        responses.add(error);

        assertThatThrownBy(() -> client.sign(VERSION, new byte[32]))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining(VERSION);
    }

    private static MockLowLevelHttpResponse error(int status) {
        return new MockLowLevelHttpResponse().setStatusCode(status).setContentType("application/json")
                .setContent("{\"error\":{\"code\":" + status + ",\"message\":\"failed\"}}");
    }

    private static String enabled(String algorithm) {
        return "{\"name\":\"" + VERSION + "\",\"state\":\"ENABLED\",\"algorithm\":\"" + algorithm + "\"}";
    }

    private void respond(String json) {
        responses.add(new MockLowLevelHttpResponse().setContentType("application/json").setContent(json));
    }
}
