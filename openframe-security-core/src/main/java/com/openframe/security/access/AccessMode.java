package com.openframe.security.access;

import java.util.Locale;

import static org.springframework.util.StringUtils.hasText;

/**
 * How a service uses the access resolver ({@code openframe.access.mode}). One key in the shared base config, so
 * every service runs the same mode and a person has the same rights everywhere.
 */
public enum AccessMode {

    /** Today's behaviour: the token's {@code roles} claim; no resolver, no store lookups. */
    OFF,

    /** Resolves every token and logs where it would differ, but still answers with today's authorities. */
    SHADOW,

    /** Answers with the resolved access. */
    ENFORCE;

    /** The configured value, case-insensitive; blank is {@link #OFF}. */
    public static AccessMode parse(String value) {
        if (!hasText(value)) {
            return OFF;
        }
        return valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
