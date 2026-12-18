package com.openframe.data.document.audit;

public enum AuditKind {
    CHANGE,
    SENSITIVE_READ,
    /**
     * A sign-in or a sign-out. A refused credential (a password, a device secret, an API key) is {@code LOGIN},
     * not {@link #REFUSAL}.
     */
    LOGIN,
    REMOTE_ACCESS,
    REFUSAL
}
