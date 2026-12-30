package com.openframe.data.repository.user;

import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.access.EffectiveRoleStage;
import com.openframe.data.repository.access.RoleHolderCount;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends MongoRepository<User, String>, BaseUserRepository<Optional<User>, Boolean, String>, CustomUserRepository {
    @Override
    Optional<User> findByEmail(String email);

    @Override
    Boolean existsByEmail(String email);

    @Override
    Boolean existsByEmailAndStatus(String email, UserStatus status);

    List<User> findByRolesInAndStatus(Collection<UserRole> roles, UserStatus status);

    /**
     * People in this status who hold one of these legacy roles or any role assignment: since roles (design doc #55,
     * section 3) a Technician, Read-only or custom-role person keeps no legacy role, only {@code access.roleId}.
     */
    @Query("{ 'status': ?1, '$or': [ { 'roles': { '$in': ?0 } }, { 'access.roleId': { '$exists': true, '$ne': null } } ] }")
    List<User> findStaffByLegacyRolesInOrAssignedAndStatus(Collection<UserRole> legacyRoles, UserStatus status);

    // Only the names of a reconcile batch's users, across tenants; only the shared stream calls it.
    @Query(fields = "{ 'tenantId': 1, 'firstName': 1, 'lastName': 1 }")
    List<User> findByTenantIdInAndIdIn(Collection<String> tenantIds, Collection<String> ids);

    /**
     * Whether a user with the given id is a member of the given tenant. Tenant-first form so the
     * shared/SaaS side (which bypasses the tenant aspect) can scope by tenant explicitly — e.g. to
     * tell a real tenant member apart from a cross-tenant super user.
     */
    boolean existsByTenantIdAndId(String tenantId, String id);

    /**
     * How many people of the tenant in this status hold each of the roles, in one grouped count; a role nobody
     * holds has no row. Names the tenant: the tenant-aware template does not filter aggregations. A document without a
     * stored assignment counts for the role its legacy {@code roles} mean ({@link EffectiveRoleStage}).
     */
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'status': ?2 } }",
            EffectiveRoleStage.ADD_EFFECTIVE_ROLE,
            EffectiveRoleStage.MATCH_ASKED_ROLES,
            EffectiveRoleStage.GROUP_BY_ROLE})
    List<RoleHolderCount> countHoldersByRole(String tenantId, Collection<String> roleIds, String status);

    /**
     * The person with this id in this tenant. Use it for any id a caller sends: {@code findById} looks in the
     * service's own tenant only under the tenant-aware template, and in every tenant without it.
     */
    Optional<User> findByTenantIdAndId(String tenantId, String id);

    /** The people with these ids in this tenant, in one query; an id the tenant does not have is left out. */
    List<User> findByTenantIdAndIdIn(String tenantId, Collection<String> ids);
}
