package com.openframe.api.security;

import com.openframe.core.exception.UnauthorizedException;
import com.openframe.security.access.Access;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.HasAccess;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.experimental.UtilityClass;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The caller's access and id, from the authentication. With {@code openframe.access.mode} on, the resolved
 * {@link Access}; with it off, the token's legacy authorities read as the built-in role they stand for (Owner,
 * Admin), so the grant rules and {@code /me} answer the same way in both modes.
 */
@UtilityClass
public class CallerAccess {

    /** The caller's access; empty for a device, a caller without a token, or a person with no legacy role. */
    public static Optional<Access> of(Authentication authentication) {
        if (authentication == null) {
            return Optional.empty();
        }
        if (authentication instanceof HasAccess hasAccess) {
            return Optional.of(hasAccess.getAccess());
        }
        return legacy(authorityNames(authentication));
    }

    /** The person's own role with a role; empty for a device, Fae, a system job or no access. */
    public static Optional<Access.WithRole> withRole(Authentication authentication) {
        return of(authentication)
                .filter(Access.WithRole.class::isInstance)
                .map(Access.WithRole.class::cast);
    }

    /**
     * Whether the caller is the person {@code userId}: the person behind a token, an API key (its owner) or Mingo
     * acting for someone; never for a device or a caller without one.
     */
    public static boolean isCaller(Authentication authentication, String userId) {
        return personOf(authentication).map(principal -> principal.getId().equals(userId)).orElse(false);
    }

    /**
     * The person's user id from the token.
     *
     * @throws UnauthorizedException for a device token or a caller without a token
     */
    public static String requireUserId(Authentication authentication) {
        return personOf(authentication).map(AuthPrincipal::getId)
                .orElseThrow(() -> new UnauthorizedException("No authenticated user in the request"));
    }

    /**
     * The person behind the authentication: a person's token, or the principal the access layer authenticates as
     * ({@code AccessAuthentication}: an API key's owner, the person Mingo acts for). Empty for a device or no person.
     */
    private static Optional<AuthPrincipal> personOf(Authentication authentication) {
        Object principal = authentication == null ? null : authentication.getPrincipal();
        AuthPrincipal person = switch (principal) {
            case Jwt jwt -> AuthPrincipal.fromJwt(jwt);
            case AuthPrincipal authPrincipal -> authPrincipal;
            case null, default -> null;
        };
        boolean isPerson = person != null && person.getActorType() != ActorType.AGENT && person.getId() != null;
        return isPerson ? Optional.of(person) : Optional.empty();
    }

    /** What today's {@code ADMIN} and {@code OWNER} authorities grant: the built-in role, every customer. */
    private static Optional<Access> legacy(Set<String> authorities) {
        if (authorities.contains(LegacyRoles.OWNER)) {
            return Optional.of(Access.staff(BuiltInRole.OWNER));
        }
        if (authorities.contains(LegacyRoles.ADMIN)) {
            return Optional.of(Access.staff(BuiltInRole.ADMIN));
        }
        return Optional.empty();
    }

    private static Set<String> authorityNames(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }
}
