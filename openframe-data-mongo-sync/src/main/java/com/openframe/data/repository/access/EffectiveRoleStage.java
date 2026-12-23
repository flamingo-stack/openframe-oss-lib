package com.openframe.data.repository.access;

/**
 * The aggregation stages that count the holders of a role on users and invitations, people from before RBAC included.
 * A document's role is its stored {@code access.roleId}; without one (missing, empty or blank) it is what the legacy
 * {@code roles} mean: {@code OWNER} when they hold OWNER, else {@code ADMIN} when they hold ADMIN, else no role. This
 * is the rule of {@code MemberAssignment.of(AccessAssignment, Collection)} in openframe-api-service-core, which the
 * resolver and the API read a person's role with; change both together.
 */
public final class EffectiveRoleStage {

    /** The legacy roles of a document, an empty list when it has none. */
    private static final String LEGACY_ROLES = "{ '$ifNull': ['$roles', []] }";

    /** The stored role id when it has any text, after trimming. */
    private static final String HAS_STORED_ROLE =
            "{ '$gt': [{ '$strLenCP': { '$trim': { 'input': { '$ifNull': ['$access.roleId', ''] } } } }, 0] }";

    /** Adds {@code effectiveRoleId}: the stored role, else Owner, else Admin from the legacy roles, else null. */
    public static final String ADD_EFFECTIVE_ROLE = "{ '$addFields': { 'effectiveRoleId': { '$cond': ["
            + HAS_STORED_ROLE + ", '$access.roleId', { '$cond': [{ '$in': ['OWNER', " + LEGACY_ROLES + "] }, 'OWNER', "
            + "{ '$cond': [{ '$in': ['ADMIN', " + LEGACY_ROLES + "] }, 'ADMIN', null] }] }] } } }";

    /** Keeps the documents whose role is one of the ids asked for, the repository method's second parameter. */
    public static final String MATCH_ASKED_ROLES = "{ '$match': { 'effectiveRoleId': { '$in': ?1 } } }";

    /** One row per role with how many documents hold it. */
    public static final String GROUP_BY_ROLE = "{ '$group': { '_id': '$effectiveRoleId', 'count': { '$sum': 1 } } }";

    private EffectiveRoleStage() {
    }
}
