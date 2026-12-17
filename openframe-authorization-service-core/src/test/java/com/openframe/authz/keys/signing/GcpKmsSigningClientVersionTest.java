package com.openframe.authz.keys.signing;

import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import com.google.api.services.cloudkms.v1.CloudKMS;
import org.junit.jupiter.api.Test;

import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** CU-17tkuw6g459 PIT follow-up: the version read the Apple KMS signer checks before its first signature. */
class GcpKmsSigningClientVersionTest {

    private static final String VERSION = "projects/p/locations/global/keyRings/apple/cryptoKeys/siwa/cryptoKeyVersions/1";

    private final List<String> calls = new ArrayList<>();
    private MockLowLevelHttpResponse response;

    private final MockHttpTransport transport = new MockHttpTransport() {
        @Override
        public LowLevelHttpRequest buildRequest(String method, String url) {
            return new MockLowLevelHttpRequest(url) {
                @Override
                public LowLevelHttpResponse execute() {
                    calls.add(method + " " + url.replaceFirst("^https://[^/]+/v1/", ""));
                    return response;
                }
            };
        }
    };

    private final GcpKmsSigningClient client = new GcpKmsSigningClient(
            new CloudKMS.Builder(transport, GsonFactory.getDefaultInstance(), null).setApplicationName("test").build());

    @Test
    void theVersionsStateAndAlgorithmAreRead() {
        response = new MockLowLevelHttpResponse().setContentType("application/json")
                .setContent("{\"name\":\"" + VERSION + "\",\"state\":\"ENABLED\",\"algorithm\":\"EC_SIGN_P256_SHA256\"}");

        assertThat(client.version(VERSION)).isEqualTo(new KmsKeyVersion("ENABLED", "EC_SIGN_P256_SHA256"));
        assertThat(calls).containsExactly("GET " + VERSION);
    }

    @Test
    void aFailedReadNamesTheVersion() {
        response = new MockLowLevelHttpResponse().setStatusCode(403).setContentType("application/json")
                .setContent("{\"error\":{\"code\":403,\"message\":\"denied\"}}");

        assertThatThrownBy(() -> client.version(VERSION)).isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining(VERSION);
    }

    @Test
    void theGcpClientIsACloudKmsClient() {
        assertThat(KmsEcClient.gcp(Duration.ofSeconds(1))).isInstanceOf(GcpKmsSigningClient.class);
    }
}
