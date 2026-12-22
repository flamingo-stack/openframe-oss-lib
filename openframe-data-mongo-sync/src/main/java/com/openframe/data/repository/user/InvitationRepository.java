package com.openframe.data.repository.user;

import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.InvitationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import com.openframe.data.repository.access.EffectiveRoleStage;
import com.openframe.data.repository.access.RoleHolderCount;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface InvitationRepository extends MongoRepository<Invitation, String>, CustomInvitationRepository {
    Optional<Invitation> findByEmailAndStatus(String email, String status);

    /** Every invitation to the address in the status; past duplicates make this a list. */
    List<Invitation> findAllByEmailAndStatus(String email, InvitationStatus status);

    Page<Invitation> findByStatusNotIn(Collection<InvitationStatus> statuses, Pageable pageable);

    /**
     * How many invitations of the tenant in this status give each of the roles, in one grouped count; a role
     * nobody is invited to has no row. Names the tenant: the tenant-aware template does not filter aggregations. An
     * invitation without a stored assignment counts for the role its legacy {@code roles} mean
     * ({@link EffectiveRoleStage}).
     */
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'status': ?2 } }",
            EffectiveRoleStage.ADD_EFFECTIVE_ROLE,
            EffectiveRoleStage.MATCH_ASKED_ROLES,
            EffectiveRoleStage.GROUP_BY_ROLE})
    List<RoleHolderCount> countHoldersByRole(String tenantId, Collection<String> roleIds, String status);

    /** The invitation with this id in this tenant; {@code findById} is not tenant-filtered. */
    Optional<Invitation> findByTenantIdAndId(String tenantId, String id);

}
