package com.openframe.authz.keys.signing;

import com.openframe.authz.keys.PemUtil;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory stand-in for Cloud KMS asymmetric signing: one RSA pair per version, the private half never leaves it.
 * Signs a SHA-256 digest with RSASSA-PKCS1-v1_5, like RSA_SIGN_PKCS1_2048_SHA256.
 */
class FakeKmsSigningClient implements KmsSigningClient {

    private final Map<String, KeyPair> versions = new ConcurrentHashMap<>();
    private final Map<String, Integer> counters = new ConcurrentHashMap<>();
    final List<String> created = new CopyOnWriteArrayList<>();
    final List<String> disabled = new CopyOnWriteArrayList<>();
    final List<String> signedWith = new CopyOnWriteArrayList<>();
    volatile boolean failCreate;
    volatile boolean failSign;
    volatile boolean failDisable;
    volatile boolean failPublicKey;
    volatile CountDownLatch holdCreate;
    final CountDownLatch createStarted = new CountDownLatch(1);

    @Override
    public String createVersion(String keyName) {
        if (failCreate) {
            throw new IllegalStateException("KMS unavailable");
        }
        createStarted.countDown();
        awaitRelease();
        int n = counters.merge(keyName, 1, Integer::sum);
        String version = keyName + "/cryptoKeyVersions/" + n;
        versions.put(version, newPair());
        created.add(version);
        return version;
    }

    @Override
    public String publicKeyPem(String versionName) {
        if (failPublicKey) {
            throw new IllegalStateException("KMS unavailable");
        }
        return PemUtil.toPublicPem(publicKey(versionName));
    }

    @Override
    public byte[] sign(String versionName, byte[] sha256Digest) {
        if (failSign) {
            throw new IllegalStateException("KMS unavailable");
        }
        signedWith.add(versionName);
        try {
            Signature rsa = Signature.getInstance("NONEwithRSA");
            rsa.initSign(versions.get(versionName).getPrivate());
            rsa.update(digestInfo(sha256Digest));
            return rsa.sign();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void disableVersion(String versionName) {
        if (failDisable) {
            throw new IllegalStateException("KMS unavailable");
        }
        disabled.add(versionName);
    }

    private void awaitRelease() {
        CountDownLatch hold = holdCreate;
        try {
            if (hold != null && !hold.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("createVersion was never released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    RSAPublicKey publicKey(String versionName) {
        return (RSAPublicKey) versions.get(versionName).getPublic();
    }

    List<String> versions() {
        return new ArrayList<>(created);
    }

    // DER prefix of a SHA-256 DigestInfo (RFC 8017, 9.2 note 1)
    private static byte[] digestInfo(byte[] digest) {
        byte[] prefix = {0x30, 0x31, 0x30, 0x0d, 0x06, 0x09, 0x60, (byte) 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x02,
                0x01, 0x05, 0x00, 0x04, 0x20};
        byte[] out = new byte[prefix.length + digest.length];
        System.arraycopy(prefix, 0, out, 0, prefix.length);
        System.arraycopy(digest, 0, out, prefix.length, digest.length);
        return out;
    }

    private static KeyPair newPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            return kpg.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
