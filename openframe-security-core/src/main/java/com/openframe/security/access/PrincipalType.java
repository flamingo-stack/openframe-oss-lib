package com.openframe.security.access;

/**
 * Who a request runs as. Each type is also an authority, so {@code @StaffOnly} and {@code @DeviceOnly} are
 * plain {@code hasAuthority} checks. A token that is none of these is refused, instead of today's "anything
 * that is not a device is an Admin".
 */
public enum PrincipalType {

    /** A person signed in to the console. */
    STAFF,

    /**
     * Mingo acting for a person: the person's own access, plus the {@code MINGO} authority so the audit and
     * the guardrails can tell it apart. Also holds {@code STAFF}.
     */
    MINGO,

    /** An External API key: the key's own role and customers. */
    API_KEY,

    /** A device agent. */
    DEVICE,

    /** Fae, the end-user assistant on a device. */
    FAE,

    /** A background job that acts for nobody. */
    SYSTEM;

    /** The authority every principal of this type holds, e.g. {@code STAFF}. */
    public String authority() {
        return name();
    }
}
