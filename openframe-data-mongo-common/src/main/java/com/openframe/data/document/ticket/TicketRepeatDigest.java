package com.openframe.data.document.ticket;

import lombok.experimental.UtilityClass;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** The digest of an alert's title and description, compared to tell a changed repeat from an unchanged one. */
@UtilityClass
public class TicketRepeatDigest {

    public static String of(String title, String description) {
        String content = Objects.toString(title, "") + '\u0000' + Objects.toString(description, "");
        return HexFormat.of().formatHex(sha256().digest(content.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
