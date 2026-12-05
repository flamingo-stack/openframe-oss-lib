package com.openframe.api.util;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.user.UserRole;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.experimental.UtilityClass;

import java.util.Arrays;
import java.util.List;

/**
 * Stateless authorization helpers shared by the domain services that take an {@link AuthPrincipal}.
 */
@UtilityClass
public class AuthPrincipalUtils {

    public static void validateAdminAccess(AuthPrincipal principal) {
        if (principal.getActorType() != ActorType.ADMIN) {
            throw new ForbiddenException(ErrorCode.FORBIDDEN, "Operation requires ADMIN access");
        }
    }

    public static boolean isAgent(AuthPrincipal principal) {
        return principal.getActorType() == ActorType.AGENT;
    }

    public static boolean isAdmin(AuthPrincipal principal) {
        return principal.getActorType() == ActorType.ADMIN;
    }

    /** Roles come from the token's roles claim, where an owner also carries ADMIN. */
    public static boolean hasAnyRole(AuthPrincipal principal, UserRole... roles) {
        List<String> granted = principal.getRoles();
        if (granted == null) {
            return false;
        }
        return Arrays.stream(roles)
                .map(UserRole::name)
                .anyMatch(granted::contains);
    }

    public static String getActorId(AuthPrincipal principal) {
        return isAgent(principal) ? principal.getMachineId() : principal.getId();
    }
}
