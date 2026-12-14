package com.openframe.data.repository.access;

import com.openframe.data.document.access.Role;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * A tenant's stored roles. Every finder names the tenant, so shared-side callers without the tenant-aware
 * template stay inside one tenant.
 */
@Repository
public interface RoleRepository extends MongoRepository<Role, String> {

    /** The role with this id in this tenant. */
    Optional<Role> findByTenantIdAndId(String tenantId, String id);

    /** The tenant's edited copy of a built-in role ({@code TECHNICIAN}, {@code READ_ONLY}), if it has one. */
    Optional<Role> findByTenantIdAndOverrides(String tenantId, String builtInRoleId);

    /** The tenant's stored roles, for the roles page. */
    List<Role> findByTenantIdOrderByNameAsc(String tenantId);

    /** How many roles the tenant has stored, for the limit of 50. */
    long countByTenantId(String tenantId);

    /** Whether the name is taken in this tenant. */
    boolean existsByTenantIdAndName(String tenantId, String name);
}
