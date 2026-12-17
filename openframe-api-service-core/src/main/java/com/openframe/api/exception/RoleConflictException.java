package com.openframe.api.exception;

import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;

/** A role change the tenant's current roles refuse: the limit, a taken name, a locked or held role, a stale edit. */
public class RoleConflictException extends ConflictException {

    private RoleConflictException(ErrorCode code, String message) {
        super(code, message);
    }

    /** The tenant already has the most custom roles allowed. */
    public static RoleConflictException limit(int max) {
        return new RoleConflictException(ErrorCode.ROLE_LIMIT, "A tenant can have up to " + max + " custom roles");
    }

    /** Another role, or a built-in one, already has the name. */
    public static RoleConflictException nameTaken(String name) {
        return new RoleConflictException(ErrorCode.ROLE_NAME_TAKEN, "A role named \"" + name + "\" already exists");
    }

    /** The change is not possible on a built-in role. */
    public static RoleConflictException locked(String message) {
        return new RoleConflictException(ErrorCode.ROLE_LOCKED, message);
    }

    /** Someone still holds the role. */
    public static RoleConflictException inUse(long users, long invitations, long apiKeys) {
        return new RoleConflictException(ErrorCode.ROLE_IN_USE, "The role is still held by " + users
                + " people, " + invitations + " open invitations and " + apiKeys
                + " API keys; give them another role first");
    }

    /** The role changed since the editor loaded it. */
    public static RoleConflictException versionConflict() {
        return new RoleConflictException(ErrorCode.VERSION_CONFLICT,
                "This role was changed by someone else. Reload it and try again.");
    }

    /** Roles below Admin are not switched on in this tenant. */
    public static RoleConflictException notEnabled() {
        return new RoleConflictException(ErrorCode.ROLES_NOT_ENABLED, "Roles are not enabled for this tenant");
    }

    /** Access names customers while customer scope is not switched on. */
    public static RoleConflictException customerScopeNotEnabled() {
        return new RoleConflictException(ErrorCode.CUSTOMER_SCOPE_NOT_ENABLED,
                "Access to selected customers is not enabled yet; give all customers");
    }
}
