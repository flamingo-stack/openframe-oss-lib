package com.openframe.access;

/** A per-pod access cache that {@link AccessCacheInvalidation} evicts: the servlet resolver or the gateway's. */
public interface AccessCache {

    /** Drops a person and the tenant's keys (one may be theirs). */
    void evictUser(String tenantId, String userId);

    /** Drops everything cached for a tenant. */
    void evictTenant(String tenantId);
}
