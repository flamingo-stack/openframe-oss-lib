package com.openframe.authz.exception;

/**
 * A request named a tenant that does not exist or is deleted, so there is nothing to serve for it
 * (no signing key is created). {@link com.openframe.authz.config.tenant.UnknownTenantFilter} answers 404.
 */
public class UnknownTenantException extends RuntimeException {
    public UnknownTenantException(String tenantId) {
        super("Unknown tenant: " + tenantId);
    }
}
