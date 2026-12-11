package com.openframe.core.util;

import lombok.experimental.UtilityClass;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * The secret an invitation is accepted with. It travels only in the invitation email, so holding it shows
 * access to the invited mailbox; the invitation's id is visible to the inviting tenant and proves nothing.
 * Only the hash is stored.
 */
@UtilityClass
public class InvitationAcceptToken {

    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    public static String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return BASE64_URL.encodeToString(bytes);
    }

    /** What is stored and looked up in place of the token. */
    public static String hash(String token) {
        return Sha256.hex(token);
    }
}
