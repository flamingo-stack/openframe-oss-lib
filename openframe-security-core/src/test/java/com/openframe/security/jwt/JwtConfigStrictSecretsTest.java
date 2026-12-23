package com.openframe.security.jwt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPrivateCrtKeySpec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Criteria 1, 2 and 5 of CU-17tkuw6g458. The test resources hold the compromised public key the
 * check must refuse. No real private key is kept: the "committed private key" is built from that
 * public key's modulus and exponent with dummy private parts, which is what the check looks at.
 */
@ExtendWith(OutputCaptureExtension.class)
class JwtConfigStrictSecretsTest {

    private static final String STRICT_ON = "openframe.security.strict-secrets.enabled=true";
    private static final String STRICT_OFF = "openframe.security.strict-secrets.enabled=false";
    private static final String PUBLIC_KEY = "jwt.public-key.value=";
    private static final String PRIVATE_KEY = "jwt.private-key.value=";
    private static final String COMMITTED_PUBLIC = resource("committed-public-key.pem");
    private static final String COMMITTED_PRIVATE = privateKeyPemOf(COMMITTED_PUBLIC);
    private static final KeyPair FRESH = newKeyPair();

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(JwtConfig.class);

    @Test
    void strictOn_freshKeyPair_bothKeysLoad() {
        runner.withPropertyValues(STRICT_ON, PUBLIC_KEY + freshPublicPem(), PRIVATE_KEY + freshPrivatePem())
                .run(context -> {
                    JwtConfig config = context.getBean(JwtConfig.class);

                    assertThat(config.loadPublicKey()).isEqualTo(FRESH.getPublic());
                    assertThat(config.loadPrivateKey()).isEqualTo(FRESH.getPrivate());
                });
    }

    @Test
    void strictOn_onlyPublicKeyConfigured_publicKeyLoads() {
        runner.withPropertyValues(STRICT_ON, PUBLIC_KEY + freshPublicPem())
                .run(context -> assertThat(context.getBean(JwtConfig.class).loadPublicKey())
                        .isEqualTo(FRESH.getPublic()));
    }

    @Test
    void strictOn_publicKeyMissing_loadFailsWithClearError() {
        runner.withPropertyValues(STRICT_ON, PRIVATE_KEY + freshPrivatePem())
                .run(context -> assertThatThrownBy(() -> context.getBean(JwtConfig.class).loadPublicKey())
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("public key is not configured"));
    }

    @Test
    void strictOn_privateKeyBlank_loadFailsWithClearError() {
        runner.withPropertyValues(STRICT_ON, PUBLIC_KEY + freshPublicPem(), PRIVATE_KEY + "   ")
                .run(context -> assertThatThrownBy(() -> context.getBean(JwtConfig.class).loadPrivateKey())
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("private key is not configured"));
    }

    @Test
    void strictOn_committedPublicKey_loadFails() {
        runner.withPropertyValues(STRICT_ON, PUBLIC_KEY + COMMITTED_PUBLIC, PRIVATE_KEY + freshPrivatePem())
                .run(context -> assertThatThrownBy(() -> context.getBean(JwtConfig.class).loadPublicKey())
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("public key"));
    }

    @Test
    void strictOn_committedPrivateKey_loadFails() {
        runner.withPropertyValues(STRICT_ON, PUBLIC_KEY + freshPublicPem(), PRIVATE_KEY + COMMITTED_PRIVATE)
                .run(context -> assertThatThrownBy(() -> context.getBean(JwtConfig.class).loadPrivateKey())
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("private key"));
    }

    @Test
    void strictOn_committedKey_errorCarriesNoKeyMaterial() {
        runner.withPropertyValues(STRICT_ON, PUBLIC_KEY + COMMITTED_PUBLIC, PRIVATE_KEY + COMMITTED_PRIVATE)
                .run(context -> {
                    JwtConfig config = context.getBean(JwtConfig.class);

                    assertThatThrownBy(config::loadPublicKey)
                            .satisfies(e -> assertNoKeyMaterial(e, COMMITTED_PUBLIC));
                    assertThatThrownBy(config::loadPrivateKey)
                            .satisfies(e -> assertNoKeyMaterial(e, COMMITTED_PRIVATE));
                });
    }

    @Test
    void strictOff_committedKeyPair_loadsAsBefore() {
        runner.withPropertyValues(STRICT_OFF, PUBLIC_KEY + COMMITTED_PUBLIC, PRIVATE_KEY + COMMITTED_PRIVATE)
                .run(context -> {
                    JwtConfig config = context.getBean(JwtConfig.class);

                    assertThat(config.loadPublicKey()).isEqualTo(RsaPems.publicKey(COMMITTED_PUBLIC));
                    assertThat(config.loadPrivateKey()).isEqualTo(RsaPems.privateKey(COMMITTED_PRIVATE));
                });
    }

    @Test
    void strictOff_committedKeyPair_warnsForEachKeyWithoutKeyMaterial(CapturedOutput output) {
        runner.withPropertyValues(STRICT_OFF, PUBLIC_KEY + COMMITTED_PUBLIC, PRIVATE_KEY + COMMITTED_PRIVATE)
                .run(context -> {
                    JwtConfig config = context.getBean(JwtConfig.class);
                    config.loadPublicKey();
                    config.loadPrivateKey();
                });

        assertThat(output.getOut())
                .contains("WARN")
                .contains("The JWT public key is the compromised key")
                .contains("The JWT private key is the compromised key")
                .doesNotContain(COMMITTED_PUBLIC.lines().skip(1).findFirst().orElseThrow());
    }

    @Test
    void strictOff_freshKeyPair_noWarning(CapturedOutput output) {
        runner.withPropertyValues(STRICT_OFF, PUBLIC_KEY + freshPublicPem(), PRIVATE_KEY + freshPrivatePem())
                .run(context -> {
                    JwtConfig config = context.getBean(JwtConfig.class);
                    config.loadPublicKey();
                    config.loadPrivateKey();
                });

        assertThat(output.getOut()).doesNotContain("compromised key");
    }

    private static void assertNoKeyMaterial(Throwable failure, String pem) {
        String body = pem.lines().filter(line -> !line.startsWith("-----")).findFirst().orElseThrow();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).doesNotContain(body).doesNotContain("-----BEGIN");
        }
    }

    private static String freshPublicPem() {
        return RsaPems.pem((RSAPublicKey) FRESH.getPublic());
    }

    private static String freshPrivatePem() {
        return RsaPems.pem((RSAPrivateKey) FRESH.getPrivate());
    }

    private static String privateKeyPemOf(String publicKeyPem) {
        RSAPublicKey committed = RsaPems.publicKey(publicKeyPem);
        BigInteger dummy = BigInteger.ONE;
        RSAPrivateCrtKeySpec spec = new RSAPrivateCrtKeySpec(committed.getModulus(), committed.getPublicExponent(),
                dummy, dummy, dummy, dummy, dummy, dummy);
        try {
            return RsaPems.pem((RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(spec));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String resource(String name) {
        try (InputStream in = JwtConfigStrictSecretsTest.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
