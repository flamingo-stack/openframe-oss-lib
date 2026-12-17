package com.openframe.api.security;

/**
 * What the grant rules answer: allowed, or refused with a reason.
 *
 * @param refusal why the change is refused; null when it is allowed
 */
public record GrantDecision(GrantRefusal refusal) {

    /** The one allowed decision. */
    private static final GrantDecision ALLOWED = new GrantDecision(null);

    /** Allowed. */
    public static GrantDecision allowed() {
        return ALLOWED;
    }

    /** Refused for {@code refusal}. */
    public static GrantDecision refused(GrantRefusal refusal) {
        return new GrantDecision(refusal);
    }

    /** Whether the change is allowed. */
    public boolean isAllowed() {
        return refusal == null;
    }
}
