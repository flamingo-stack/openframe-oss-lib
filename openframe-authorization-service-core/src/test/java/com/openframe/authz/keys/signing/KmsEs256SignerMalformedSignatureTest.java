package com.openframe.authz.keys.signing;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static com.openframe.authz.keys.signing.FakeKmsEcClient.VERSION;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** CU-17tkuw6g459 PIT follow-up (criterion 9): bytes that are no signature at all never pass the check. */
class KmsEs256SignerMalformedSignatureTest {

    private final FakeKmsEcClient real = new FakeKmsEcClient();

    private final KmsEcClient garbage = new KmsEcClient() {
        @Override
        public KmsKeyVersion version(String versionName) {
            return real.version(versionName);
        }

        @Override
        public String publicKeyPem(String versionName) {
            return real.publicKeyPem(versionName);
        }

        @Override
        public byte[] sign(String versionName, byte[] sha256Digest) {
            return new byte[] {1, 2, 3};
        }
    };

    @Test
    void aMalformedSignatureIsRefusedAsNotVerifying() {
        KmsEs256Signer signer = new KmsEs256Signer(garbage, VERSION);

        assertThatThrownBy(() -> signer.sign("input".getBytes(StandardCharsets.US_ASCII)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not verify").hasMessageContaining(VERSION);
    }
}
