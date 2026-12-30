package com.openframe.data.repository.access;

import com.openframe.data.document.access.AccessSettings;
import org.springframework.data.repository.Repository;

import java.util.Optional;

/**
 * A tenant's access settings. Every method names the tenant, so the auth server on the shared side, where no
 * tenant-aware template adds it, reads one tenant only.
 */
@org.springframework.stereotype.Repository
public interface AccessSettingsRepository extends Repository<AccessSettings, String> {

    /** Creates or updates the settings; a stale {@code version} fails with {@code OptimisticLockingFailureException}. */
    AccessSettings save(AccessSettings settings);

    /** The tenant's settings, if it has any. */
    Optional<AccessSettings> findFirstByTenantId(String tenantId);
}
