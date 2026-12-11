package com.openframe.data.repository.organization;

import com.openframe.data.document.organization.Organization;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Repository for Organization document operations.
 * Provides standard CRUD operations and custom queries for organizations.
 */
@Repository
public interface OrganizationRepository extends MongoRepository<Organization, String>, CustomOrganizationRepository {

    /**
     * Find organization by organizationId
     * @param organizationId unique organization identifier
     * @return Optional containing the organization if found
     */
    Optional<Organization> findByOrganizationId(String organizationId);

    List<Organization> findByTenantIdInAndOrganizationIdIn(Collection<String> tenantIds, Collection<String> organizationIds);

    @ReadPreference("primary")
    @Query(fields = "{ 'organizationId': 1, '_id': 0 }")
    List<OrganizationId> findOrganizationIdsOnPrimaryByTenantIdAndOrganizationIdIn(String tenantId,
                                                                                    Collection<String> organizationIds);

    /**
     * Find organization by name
     * @param name organization name
     * @return Optional containing the organization if found
     */
    Optional<Organization> findByName(String name);

    /**
     * Find the default organization (where isDefault = true)
     * @return Optional containing the default organization if found
     */
    Optional<Organization> findByIsDefaultTrue();

    /**
     * Whether the tenant already has its default organization. Keyed explicitly by tenantId for
     * shared-plane callers (tenant registration), where queries are not auto-scoped to a tenant.
     * @param tenantId tenant identifier
     * @return true if a default organization exists for the tenant
     */
    boolean existsByTenantIdAndIsDefaultTrue(String tenantId);

    /**
     * Find organizations by organizationIds (for batch loading)
     * @param organizationIds collection of organization identifiers (can be Set or List)
     * @return list of organizations
     */
    List<Organization> findByOrganizationIdIn(Set<String> organizationIds);

    /** Carries the customer identifier used to check profile assignments. */
    record OrganizationId(String organizationId) {
    }
}

