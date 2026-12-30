package com.openframe.access;

import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.security.authentication.InsufficientAuthenticationException;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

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

    /** Where a person's role comes from: today's token roles, or the store with enforce. */
    private final RoleSource roleSource;

    /** Today's token roles, for subclasses that only change how a principal is authenticated (test fixtures). */
    protected MingoAccess() {
        this(new TokenRoles());
    }

    private MingoAccess(RoleSource roleSource) {
        this.roleSource = roleSource;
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
            return new MingoAccess(new StoredRoles(tokenAccess));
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
        Access access = shape.isPerson() ? roleSource.accessOf(shape) : TokenShape.deviceAccess();
        return new AccessAuthentication(asker, null, access, LegacyRoles.of(access));
    }

    /**
     * What {@link #authenticationFor} answers for each of these people, by user id, for a caller that has just read
     * them from the store: with enforce nobody is read again and each role is read once. A person Mingo cannot act for
     * (no role, not active) is absent.
     *
     * @throws com.openframe.security.access.AccessUnavailableException when the store fails
     */
    public Map<String, AccessAuthentication> authenticationsFor(Collection<User> people) {
        Map<String, Access.WithRole> accessById = roleSource.accessOf(people);
        return people.stream()
                .filter(person -> accessById.containsKey(person.getId()))
                .collect(Collectors.toMap(User::getId, person -> asMingo(person, accessById.get(person.getId()))));
    }

    private static AccessAuthentication asMingo(User person, Access access) {
        return new AccessAuthentication(principalOf(person), null, access, LegacyRoles.of(access));
    }

    /**
     * The person as their token names them: the effective legacy roles the authorization server puts in the
     * {@code roles} claim (an Owner also carries Admin).
     */
    static AuthPrincipal principalOf(User person) {
        List<String> roles = UserRole.effective(person.getRoles()).stream().map(UserRole::name).toList();
        return AuthPrincipal.builder()
                .id(person.getId())
                .email(person.getEmail())
                .firstName(person.getFirstName())
                .lastName(person.getLastName())
                .roles(roles)
                .tenantId(person.getTenantId())
                .actorType(ActorType.ADMIN)
                .build();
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

    /** Where a person's role comes from. */
    private interface RoleSource {

        /**
         * The access of the person a token names.
         *
         * @throws InsufficientAuthenticationException for a person who holds no role
         */
        Access accessOf(TokenShape person);

        /** The access of people just read from the store, by user id; someone Mingo cannot act for is absent. */
        Map<String, Access.WithRole> accessOf(Collection<User> people);
    }

    /** Mode off or shadow, today's roles: {@code OWNER} the Owner, {@code ADMIN} an Admin; no store is read. */
    private static final class TokenRoles implements RoleSource {

        @Override
        public Access accessOf(TokenShape person) {
            return legacyRole(person.roles())
                    .map(MingoAccess::mingo)
                    .orElseThrow(() -> new InsufficientAuthenticationException(
                            "Mingo cannot act for a person without a role"));
        }

        @Override
        public Map<String, Access.WithRole> accessOf(Collection<User> people) {
            Map<String, Access.WithRole> accessById = new HashMap<>();
            for (User person : people) {
                if (person.getStatus() == UserStatus.ACTIVE) {
                    List<String> roles = principalOf(person).getRoles();
                    legacyRole(roles).ifPresent(role -> accessById.put(person.getId(), mingo(role)));
                }
            }
            return accessById;
        }

        private static Optional<BuiltInRole> legacyRole(List<String> roles) {
            if (roles.contains(LegacyRoles.OWNER)) {
                return Optional.of(BuiltInRole.OWNER);
            }
            if (roles.contains(LegacyRoles.ADMIN)) {
                return Optional.of(BuiltInRole.ADMIN);
            }
            return Optional.empty();
        }
    }

    /** Mode enforce: the role assigned in the store. */
    private record StoredRoles(TokenAccess tokenAccess) implements RoleSource {

        @Override
        public Access accessOf(TokenShape person) {
            return tokenAccess.person(PrincipalType.MINGO, person);
        }

        @Override
        public Map<String, Access.WithRole> accessOf(Collection<User> people) {
            return tokenAccess.people(PrincipalType.MINGO, people);
        }
    }
}
