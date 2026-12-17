package com.openframe.authz.keys.signing;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.impl.ECDSA;
import lombok.RequiredArgsConstructor;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * ES256 signatures from one Cloud KMS EC_SIGN_P256_SHA256 key version. The version is checked before its first
 * signature, and every signature is verified with the version's public key before it is handed out.
 */
@RequiredArgsConstructor
public class KmsEs256Signer {

    public static final String ALGORITHM = "EC_SIGN_P256_SHA256";
    private static final String ENABLED = "ENABLED";
    private static final int ES256_SIGNATURE_LENGTH = 64;
    private static final byte[] PROBE = "openframe-apple-kms-check".getBytes(StandardCharsets.US_ASCII);

    private final KmsEcClient kms;
    private final String versionName;
    private volatile PublicKey publicKey;

    public String versionName() {
        return versionName;
    }

    /** The JOSE (R||S, 64 bytes) signature of the signing input. */
    public byte[] sign(byte[] signingInput) {
        PublicKey verifier = usableKey();
        byte[] digest = sha256(signingInput);
        byte[] der;
        try {
            der = kms.sign(versionName, digest);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Cloud KMS could not sign with " + versionName + ": " + e.getMessage(), e);
        }
        if (!verifies(verifier, signingInput, der)) {
            throw new IllegalStateException("Cloud KMS answered with a signature that does not verify with the public key of "
                    + versionName);
        }
        try {
            return ECDSA.transcodeSignatureToConcat(der, ES256_SIGNATURE_LENGTH);
        } catch (JOSEException e) {
            throw new IllegalStateException("Cloud KMS answered with a malformed signature for " + versionName, e);
        }
    }

    /** Checks the version can sign: enabled, the right algorithm, and a test signature verifies. */
    public void check() {
        sign(PROBE);
    }

    // The version and its public key are read once; a version that fails the check is read again next time
    private PublicKey usableKey() {
        PublicKey key = publicKey;
        if (key == null) {
            synchronized (this) {
                key = publicKey;
                if (key == null) {
                    KmsKeyVersion version = kms.version(versionName);
                    requireUsable(version);
                    String pem = kms.publicKeyPem(versionName);
                    key = parsePublicKey(pem);
                    publicKey = key;
                }
            }
        }
        return key;
    }

    private void requireUsable(KmsKeyVersion version) {
        if (!ENABLED.equals(version.state())) {
            throw new IllegalStateException("Cloud KMS version " + versionName + " is " + version.state()
                    + ", it must be " + ENABLED + " to sign");
        }
        if (!ALGORITHM.equals(version.algorithm())) {
            throw new IllegalStateException("Cloud KMS version " + versionName + " is " + version.algorithm()
                    + ", ES256 needs " + ALGORITHM);
        }
    }

    private PublicKey parsePublicKey(String pem) {
        String base64 = pem.replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        try {
            byte[] der = Base64.getDecoder().decode(base64);
            X509EncodedKeySpec spec = new X509EncodedKeySpec(der);
            return KeyFactory.getInstance("EC").generatePublic(spec);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot read the public key of Cloud KMS version " + versionName, e);
        }
    }

    private static boolean verifies(PublicKey key, byte[] input, byte[] der) {
        try {
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(key);
            verifier.update(input);
            return verifier.verify(der);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
