package com.openframe.core.service;

import com.openframe.core.util.Sha256;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class SecretKeyGenerator {

    private static final Integer KEY_LENGTH = 32;

    // Alphanumeric only: the key is pasted unquoted into install commands, and a leading '-' was parsed as a CLI flag
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final Pattern KEY_SHAPE = Pattern.compile("[A-Za-z0-9]{" + KEY_LENGTH + "}");

    private final SecureRandom secureRandom = new SecureRandom();

    public String generate() {
        StringBuilder key = new StringBuilder(KEY_LENGTH);
        for (int i = 0; i < KEY_LENGTH; i++) {
            key.append(ALPHABET.charAt(secureRandom.nextInt(ALPHABET.length())));
        }
        return key.toString();
    }

    public static String derive(String seed) {
        byte[] digest = Sha256.bytes(seed);
        StringBuilder key = new StringBuilder(KEY_LENGTH);
        for (int i = 0; i < KEY_LENGTH; i++) {
            int value = Byte.toUnsignedInt(digest[i]);
            key.append(ALPHABET.charAt(value % ALPHABET.length()));
        }
        return key.toString();
    }

    public static boolean hasKeyShape(String value) {
        return value != null && KEY_SHAPE.matcher(value).matches();
    }

}
