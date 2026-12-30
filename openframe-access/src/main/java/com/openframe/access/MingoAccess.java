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

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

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

    /** A person's access for Mingo: today's token role, or the store's with enforce. */
    private final Function<TokenShape, Access> personAccess;

    /** Reads a tenant's people in bulk before they are asked for one by one; nothing to read on token roles. */
    private final BiConsumer<String, Collection<String>> preload;

    /** Today's token roles, for subclasses that only change how a principal is authenticated (test fixtures). */
    protected MingoAccess() {
        this(MingoAccess::fromTokenRoles, (tenantId, userIds) -> { });
    }

    private MingoAccess(Function<TokenShape, Access> personAccess, BiConsumer<String, Collection<String>> preload) {
        this.personAccess = personAccess;
        this.preload = preload;
    }

    /** With {@code openframe.access.mode} off: the person's role is today's token role; no store is read. */
    public static MingoAccess onTokenRoles() {
        return new MingoAccess();
    }

    /**
     * With the mode on: shadow still answers with today's token role, enforce reads the store on every call.
     *
     * @param tokenAccess the store lookup; required, so a service that runs the resolver never gives Mingo today's
     *                    rights by accident
     */
    public static MingoAccess onStore(AccessMode mode, TokenAccess tokenAccess) {
        Objects.requireNonNull(tokenAccess, "tokenAccess");
        if (mode == AccessMode.ENFORCE) {
            return new MingoAccess(person -> tokenAccess.person(PrincipalType.MINGO, person),
                    (tenantId, userIds) -> tokenAccess.preload(PrincipalType.MINGO, tenantId, userIds));
        }
        return onTokenRoles();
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
        Access access = shape.isPerson() ? personAccess.apply(shape) : TokenShape.deviceAccess();
        return new AccessAuthentication(asker, null, access, LegacyRoles.of(access));
    }

    /**
     * Call it before {@link #authenticationFor} for many people of one tenant: with enforce they are read in one query
     * instead of one each. It changes no answer.
     *
     * @throws com.openframe.security.access.AccessUnavailableException when the store fails
     */
    public void preload(String tenantId, Collection<String> userIds) {
        preload.accept(tenantId, userIds);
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

    /** Mingo for the person as today's token says: {@code OWNER} the Owner, {@code ADMIN} an Admin. */
    private static Access fromTokenRoles(TokenShape person) {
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
