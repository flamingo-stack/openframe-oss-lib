package com.openframe.security.jwt;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.KeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RsaPems {

    private static final String RSA = "RSA";
    private static final String PUBLIC_KEY_LABEL = "PUBLIC KEY";
    private static final String PRIVATE_KEY_LABEL = "PRIVATE KEY";
    private static final String PEM_TEMPLATE = "-----BEGIN %s-----\n%s\n-----END %s-----\n";
    private static final String PEM_FORMAT = "-----BEGIN %s-----([A-Za-z0-9+/=\\s]+)-----END %s-----\\s*";
    private static final Pattern PUBLIC_KEY_FORMAT = formatOf(PUBLIC_KEY_LABEL);
    private static final Pattern PRIVATE_KEY_FORMAT = formatOf(PRIVATE_KEY_LABEL);
    private static final int BODY = 1;
    private static final int LINE_LENGTH = 64;
    private static final byte[] LINE_SEPARATOR = {'\n'};
    private static final String NO_TEXT = "";
    private static final String INVALID_PUBLIC_KEY = "Invalid RSA public key PEM";
    private static final String INVALID_PRIVATE_KEY = "Invalid RSA private key PEM";

    public static RSAPublicKey publicKey(String pem) {
        try {
            byte[] encoded = encodedKey(pem, PUBLIC_KEY_FORMAT);
            KeySpec keySpec = new X509EncodedKeySpec(encoded);
            PublicKey key = KeyFactory.getInstance(RSA).generatePublic(keySpec);
            return (RSAPublicKey) key;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalArgumentException(INVALID_PUBLIC_KEY, e);
        }
    }

    public static RSAPrivateKey privateKey(String pem) {
        try {
            byte[] encoded = encodedKey(pem, PRIVATE_KEY_FORMAT);
            KeySpec keySpec = new PKCS8EncodedKeySpec(encoded);
            PrivateKey key = KeyFactory.getInstance(RSA).generatePrivate(keySpec);
            return (RSAPrivateKey) key;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalArgumentException(INVALID_PRIVATE_KEY, e);
        }
    }

    public static String pem(RSAPublicKey key) {
        byte[] encoded = key.getEncoded();
        return pem(PUBLIC_KEY_LABEL, encoded);
    }

    public static String pem(RSAPrivateKey key) {
        byte[] encoded = key.getEncoded();
        return pem(PRIVATE_KEY_LABEL, encoded);
    }

    private static String pem(String label, byte[] encoded) {
        String body = Base64.getMimeEncoder(LINE_LENGTH, LINE_SEPARATOR).encodeToString(encoded);
        return PEM_TEMPLATE.formatted(label, body, label);
    }

    private static byte[] encodedKey(String pem, Pattern format) {
        String text = Objects.requireNonNullElse(pem, NO_TEXT);
        Matcher matcher = format.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Not a PEM of the expected kind");
        }
        String body = matcher.group(BODY);
        return Base64.getMimeDecoder().decode(body);
    }

    private static Pattern formatOf(String label) {
        String format = PEM_FORMAT.formatted(label, label);
        return Pattern.compile(format);
    }
}
