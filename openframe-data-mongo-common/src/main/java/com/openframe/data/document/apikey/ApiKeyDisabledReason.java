package com.openframe.data.document.apikey;

/**
 * Why the system disabled a key (design doc #55, decision 14). A key the system disabled is never enabled again,
 * automatically or by hand: the owner creates a new one. A key the owner disabled carries no reason.
 */
public enum ApiKeyDisabledReason {

    /** The owner's role or customers were reduced, and the key allowed more than the owner now has. */
    OWNER_ACCESS_REDUCED,

    /** The owner was removed from the tenant. */
    OWNER_REMOVED,

    /** The key passed its expiry. */
    EXPIRED
}
