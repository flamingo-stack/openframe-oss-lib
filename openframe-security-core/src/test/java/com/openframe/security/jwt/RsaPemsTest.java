package com.openframe.security.jwt;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RsaPemsTest {

    private static final int KEY_SIZE = 2048;
    private static final int PEM_LINE_LENGTH = 64;
    private static final RSAKey KEY = newKey();

    @Test
    void pem_publicKey_pemThatReadsBackToTheSameKey() throws JOSEException {
        // setup
        RSAPublicKey publicKey = KEY.toRSAPublicKey();

        // execution
        String pem = RsaPems.pem(publicKey);

        // verifications
        assertThat(pem)
                .startsWith("-----BEGIN PUBLIC KEY-----\n")
                .endsWith("\n-----END PUBLIC KEY-----\n");
        assertThat(pem.lines()).allSatisfy(line -> assertThat(line).hasSizeLessThanOrEqualTo(PEM_LINE_LENGTH));
        assertThat(RsaPems.publicKey(pem)).isEqualTo(publicKey);
    }

    @Test
    void pem_privateKey_pemThatReadsBackToTheSameKey() throws JOSEException {
        // setup
        RSAPrivateKey privateKey = KEY.toRSAPrivateKey();

        // execution
        String pem = RsaPems.pem(privateKey);

        // verifications
        assertThat(pem)
                .startsWith("-----BEGIN PRIVATE KEY-----\n")
                .endsWith("\n-----END PRIVATE KEY-----\n");
        assertThat(pem.lines()).allSatisfy(line -> assertThat(line).hasSizeLessThanOrEqualTo(PEM_LINE_LENGTH));
        assertThat(RsaPems.privateKey(pem)).isEqualTo(privateKey);
    }

    @Test
    void publicKey_pemOnOneLine_read() throws JOSEException {
        // setup
        RSAPublicKey publicKey = KEY.toRSAPublicKey();
        String onOneLine = RsaPems.pem(publicKey).replace("\n", "");

        // execution
        RSAPublicKey read = RsaPems.publicKey(onOneLine);

        // verifications
        assertThat(read).isEqualTo(publicKey);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "not-a-key", "-----BEGIN PUBLIC KEY-----\n!!!\n-----END PUBLIC KEY-----\n"})
    void publicKey_notAPublicKeyPem_refused(String pem) {
        // setup

        // execution
        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> RsaPems.publicKey(pem));

        // verifications
        assertThat(refusal).hasMessage("Invalid RSA public key PEM");
    }

    @Test
    void publicKey_pemOfAPrivateKey_refused() throws JOSEException {
        // setup
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());

        // execution
        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> RsaPems.publicKey(privatePem));

        // verifications
        assertThat(refusal).hasMessage("Invalid RSA public key PEM");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "not-a-key", "-----BEGIN PRIVATE KEY-----\n!!!\n-----END PRIVATE KEY-----\n"})
    void privateKey_notAPrivateKeyPem_refused(String pem) {
        // setup

        // execution
        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> RsaPems.privateKey(pem));

        // verifications
        assertThat(refusal).hasMessage("Invalid RSA private key PEM");
    }

    @Test
    void privateKey_pemOfAPublicKey_refused() throws JOSEException {
        // setup
        String publicPem = RsaPems.pem(KEY.toRSAPublicKey());

        // execution
        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> RsaPems.privateKey(publicPem));

        // verifications
        assertThat(refusal).hasMessage("Invalid RSA private key PEM");
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(KEY_SIZE).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
