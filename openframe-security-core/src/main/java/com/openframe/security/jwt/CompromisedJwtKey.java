package com.openframe.security.jwt;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.HexFormat;

/**
 * The RSA key pair once committed to the repositories (public ones included), known by the SHA-256
 * of its public key's X.509 encoding. A private key is matched by its public part, so any encoding
 * of the same key is caught.
 */
final class CompromisedJwtKey {

    private static final String FINGERPRINT = "26f63f26b0db2714f67cef266056fdbe4179216b5020bf2ba64f80ddbcf8f5fa";

    private CompromisedJwtKey() {
    }

    static boolean is(RSAPublicKey key) {
        return FINGERPRINT.equals(fingerprint(key));
    }

    static boolean is(RSAPrivateKey key) {
        return key instanceof RSAPrivateCrtKey crt && is(publicPartOf(crt));
    }

    private static RSAPublicKey publicPartOf(RSAPrivateCrtKey key) {
        try {
            RSAPublicKeySpec spec = new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent());
            return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot derive the public part of the JWT private key", e);
        }
    }

    private static String fingerprint(RSAPublicKey key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
