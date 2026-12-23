package com.openframe.data.repository.access;

import com.openframe.data.document.access.Role;
import org.springframework.data.mongodb.core.annotation.Collation;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/**
 * A tenant's stored roles. Every method names the tenant, and none of {@code MongoRepository}'s tenant-less
 * methods ({@code findById}, {@code findAll}, {@code deleteAll}) is exposed, so a shared-side caller without the
 * tenant-aware template stays inside one tenant.
 */
@org.springframework.stereotype.Repository
public interface RoleRepository extends Repository<Role, String> {

    /** Creates or updates a role; a stale {@code version} fails with {@code OptimisticLockingFailureException}. */
    Role save(Role role);

    /** The role with this id in this tenant. */
    Optional<Role> findByTenantIdAndId(String tenantId, String id);

    /** The tenant's edited copy of a built-in role ({@code TECHNICIAN}, {@code READ_ONLY}), if it has one. */
    Optional<Role> findByTenantIdAndOverrides(String tenantId, String builtInRoleId);

    /** The tenant's stored roles, for the roles page. */
    List<Role> findByTenantIdOrderByNameAsc(String tenantId);

    /** How many roles the tenant has stored, for the limit of 50. */
    long countByTenantId(String tenantId);

    /** How many custom roles the tenant has: the stored ones that override no built-in role. */
    long countByTenantIdAndOverridesIsNull(String tenantId);

    /** Whether the name is taken in this tenant, ignoring case, the same way the unique index compares it. */
    @Collation(Role.NAME_COLLATION)
    boolean existsByTenantIdAndName(String tenantId, String name);

    /** Deletes the role with this id in this tenant; returns how many were deleted (0 or 1). */
    long deleteByTenantIdAndId(String tenantId, String id);
}
