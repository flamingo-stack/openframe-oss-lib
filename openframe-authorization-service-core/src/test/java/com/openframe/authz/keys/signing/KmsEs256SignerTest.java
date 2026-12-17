package com.openframe.authz.keys.signing;

import com.nimbusds.jose.crypto.impl.ECDSA;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.Signature;

import static com.openframe.authz.keys.signing.FakeKmsEcClient.VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Criteria 3, 7, 9 and 10 of CU-17tkuw6g459. */
class KmsEs256SignerTest {

    private static final byte[] INPUT = "header.claims".getBytes(StandardCharsets.US_ASCII);

    private final FakeKmsEcClient kms = new FakeKmsEcClient();
    private final KmsEs256Signer signer = new KmsEs256Signer(kms, VERSION);

    @Test
    void theSignatureIsJoseRAndSOf64BytesAndVerifiesWithTheVersionsPublicKey() throws Exception {
        byte[] jose = signer.sign(INPUT);

        assertThat(jose).hasSize(64);
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(kms.publicKey());
        verifier.update(INPUT);
        assertThat(verifier.verify(ECDSA.transcodeSignatureToDER(jose))).isTrue();
    }

    @Test
    void aVersionThatIsNotEnabledIsRefusedNamingTheVersion() {
        kms.state = "DISABLED";

        assertThatThrownBy(() -> signer.sign(INPUT)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(VERSION).hasMessageContaining("DISABLED");
        assertThat(kms.signCalls).hasValue(0);
    }

    @Test
    void aVersionOfAnotherAlgorithmIsRefusedNamingTheAlgorithm() {
        kms.algorithm = "RSA_SIGN_PKCS1_2048_SHA256";

        assertThatThrownBy(() -> signer.sign(INPUT)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(VERSION).hasMessageContaining("RSA_SIGN_PKCS1_2048_SHA256");
        assertThat(kms.signCalls).hasValue(0);
    }

    @Test
    void theVersionIsCheckedOnTheFirstSignatureOnly() {
        signer.sign(INPUT);
        signer.sign(INPUT);

        assertThat(kms.versionCalls).hasValue(1);
    }

    @Test
    void aSignatureThatDoesNotVerifyWithThePublicKeyIsRefused() {
        kms.signWithAnotherKey = true;

        assertThatThrownBy(() -> signer.sign(INPUT)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(VERSION);
    }

    @Test
    void thePublicKeyIsReadFromKmsOnce() {
        signer.sign(INPUT);
        signer.sign(INPUT);
        signer.sign(INPUT);

        assertThat(kms.publicKeyCalls).hasValue(1);
        assertThat(kms.signCalls).hasValue(3);
    }

    @Test
    void aKmsErrorFailsTheSignatureNamingTheVersion() {
        kms.failSign = true;

        assertThatThrownBy(() -> signer.sign(INPUT)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(VERSION);
    }

    @Test
    void theCheckSignsOnceAndVerifies() {
        signer.check();

        assertThat(kms.versionCalls).hasValue(1);
        assertThat(kms.signCalls).hasValue(1);
    }

    @Test
    void theCheckFailsWhenTheTestSignatureDoesNotVerify() {
        kms.signWithAnotherKey = true;

        assertThatThrownBy(signer::check).isInstanceOf(IllegalStateException.class).hasMessageContaining(VERSION);
    }
}
