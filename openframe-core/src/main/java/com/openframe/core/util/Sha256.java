package com.openframe.core.util;

import lombok.experimental.UtilityClass;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@UtilityClass
public class Sha256 {

    private static final String ALGORITHM = "SHA-256";

    public static String hex(String value) {
        byte[] digest = bytes(value);
        return HexFormat.of().formatHex(digest);
    }

    public static byte[] bytes(String value) {
        try {
            return MessageDigest.getInstance(ALGORITHM).digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(ALGORITHM + " is not available", e);
        }
    }
}
