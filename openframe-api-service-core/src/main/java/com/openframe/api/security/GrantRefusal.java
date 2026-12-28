package com.openframe.api.security;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Why the grant rules refuse a change; also the {@code reason} on an employee row the caller cannot change. */
@Getter
@RequiredArgsConstructor
public enum GrantRefusal {

    /** The caller has no role (a device, or a person with no access). */
    NO_ACCESS("You have no role that can grant access"),

    /** The caller lacks the permission the change needs. */
    NO_PERMISSION("You do not have permission to change access"),

    /** Nobody changes their own role or customers. */
    SELF("You cannot change your own access"),

    /** Nobody edits or deletes the role they hold. */
    OWN_ROLE("You cannot change or delete your own role"),

    /** The Owner is never changed and never given. */
    OWNER("The Owner's access cannot be changed or given"),

    /** Only an active person's access can be changed. */
    NOT_ACTIVE("Only an active person's access can be changed"),

    /** The person already has access beyond the caller's. */
    ABOVE_YOUR_ACCESS("This person has access beyond yours"),

    /** A level in the role is above the caller's level on that area. */
    ROLE_ABOVE_YOURS("This role allows more than your own role"),

    /** A customer outside the caller's own customers. */
    CUSTOMERS_OUTSIDE_YOURS("You can only give customers you have yourself"),

    /** Roles below Admin are offered only when roles are on. */
    ROLES_NOT_ENABLED("Roles are not enabled for this tenant");

    /** Shown to the person who tried. */
    private final String message;
}
