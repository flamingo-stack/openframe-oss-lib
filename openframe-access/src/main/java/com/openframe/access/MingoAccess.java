package com.openframe.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.security.authentication.InsufficientAuthenticationException;

import java.util.List;
import java.util.Objects;

/**
 * The authentication a Mingo tool runs under (design doc #55, section 4), so the method security on the tool's
 * handler checks it like any API call. The person who asked acts as {@link PrincipalType#MINGO} with their own role,
 * so ownership transfer and the legacy {@code OWNER} never run through Mingo; a device stays the device; a run nobody
 * asked for is {@link PrincipalType#SYSTEM}. Built again for every call, so a role change applies to the next tool.
 * <p>
 * The principal is read as its token was ({@link TokenShape}). With {@code openframe.access.mode} off or shadow the
 * person's role is today's, from the token's roles as the servlet chain reads them ({@code OWNER} the Owner,
 * {@code ADMIN} an Admin); with enforce it comes from the store through {@link TokenAccess}.
 */
public class MingoAccess {

    /** The principal of a system run; it names nobody. */
    static final String SYSTEM_ID = "system";

    private final AccessMode mode;

    /** The store lookup; null while the mode is off. */
    private final TokenAccess tokenAccess;

    /**
     * @param tokenAccess the store lookup; required unless {@code mode} is off, so a service that runs the resolver
     *                    never gives Mingo today's rights instead
     */
    public MingoAccess(AccessMode mode, TokenAccess tokenAccess) {
        this.mode = Objects.requireNonNull(mode, "mode");
        this.tokenAccess = mode == AccessMode.OFF ? null : Objects.requireNonNull(tokenAccess, "tokenAccess");
    }

    /**
     * What a tool runs as for {@code asker}: a person as Mingo with their role, a device as itself, nobody as the
     * system.
     *
     * @throws InsufficientAuthenticationException for a person who holds no role
     */
    public AccessAuthentication authenticationFor(AuthPrincipal asker) {
        if (asker == null) {
            return system();
        }
        TokenShape shape = TokenShape.of(asker);
        Access access = shape.isPerson() ? mingoFor(shape) : TokenShape.deviceAccess();
        return new AccessAuthentication(asker, null, access, LegacyRoles.of(access));
    }

    /** A background run that acts for nobody, across every customer. */
    public static AccessAuthentication system() {
        AuthPrincipal system = AuthPrincipal.builder().id(SYSTEM_ID).roles(List.of()).build();
        return new AccessAuthentication(system, null, Access.system());
    }

    /** A built-in role held by Mingo for a person. */
    static Access.WithRole mingo(BuiltInRole role) {
        return new Access.WithRole(PrincipalType.MINGO, role.getId(), role.getTemplateLevels(),
                CustomerScope.allCustomers());
    }

    /** Mingo for the person: their stored role with enforce, today's token role otherwise. */
    private Access mingoFor(TokenShape person) {
        if (mode == AccessMode.ENFORCE) {
            return tokenAccess.person(PrincipalType.MINGO, person);
        }
        List<String> roles = person.roles();
        if (roles.contains(LegacyRoles.OWNER)) {
            return mingo(BuiltInRole.OWNER);
        }
        if (roles.contains(LegacyRoles.ADMIN)) {
            return mingo(BuiltInRole.ADMIN);
        }
        throw new InsufficientAuthenticationException("Mingo cannot act for a person without a role");
    }
}
