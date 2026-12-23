package com.openframe.authz.keys.signing;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory stand-in for a Cloud KMS EC_SIGN_P256_SHA256 key version: signs a SHA-256 digest and answers with a DER
 * ECDSA signature, like asymmetricSign. The private half never leaves it.
 */
public class FakeKmsEcClient implements KmsEcClient {

    public static final String VERSION =
            "projects/p/locations/global/keyRings/apple/cryptoKeys/sign-in-with-apple/cryptoKeyVersions/1";

    private final KeyPair keyPair = newPair();
    private final KeyPair otherPair = newPair();
    public final AtomicInteger signCalls = new AtomicInteger();
    public final AtomicInteger publicKeyCalls = new AtomicInteger();
    public final AtomicInteger versionCalls = new AtomicInteger();
    public volatile String state = "ENABLED";
    public volatile String algorithm = KmsEs256Signer.ALGORITHM;
    public volatile boolean failSign;
    public volatile boolean signWithAnotherKey;
    public volatile CountDownLatch holdSign;

    @Override
    public KmsKeyVersion version(String versionName) {
        versionCalls.incrementAndGet();
        return new KmsKeyVersion(state, algorithm);
    }

    @Override
    public String publicKeyPem(String versionName) {
        publicKeyCalls.incrementAndGet();
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keyPair.getPublic().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
    }

    @Override
    public byte[] sign(String versionName, byte[] sha256Digest) {
        signCalls.incrementAndGet();
        awaitRelease();
        if (failSign) {
            throw new IllegalStateException("Cloud KMS could not sign with " + versionName);
        }
        try {
            Signature signature = Signature.getInstance("NONEwithECDSA");
            signature.initSign(signWithAnotherKey ? otherPair.getPrivate() : keyPair.getPrivate());
            signature.update(sha256Digest);
            return signature.sign();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public PublicKey publicKey() {
        return keyPair.getPublic();
    }

    private void awaitRelease() {
        CountDownLatch hold = holdSign;
        if (hold == null) {
            return;
        }
        try {
            hold.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static KeyPair newPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
