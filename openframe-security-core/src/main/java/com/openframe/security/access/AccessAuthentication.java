package com.openframe.security.access;

import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Transient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.util.StringUtils;

import java.io.Serial;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The authenticated request: who it is ({@link AuthPrincipal}) and what it may do ({@link Access}), with the
 * token's legacy authorities kept during the migration. {@link Transient}: rebuilt on every request, never saved
 * in a session, so no stored copy outlives a role change or a lib release.
 */
@Transient
@Getter
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
public class AccessAuthentication extends AbstractAuthenticationToken implements HasAccess {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The identity from the token or the API key; its id is the authentication's name. */
    @EqualsAndHashCode.Include
    private final AuthPrincipal principal;

    /** The verified token (a {@code Jwt}), or null for an API key; dropped on serialization. */
    private final transient Object credentials;

    /** What the request may do and where. */
    @EqualsAndHashCode.Include
    private final Access access;

    /** The only authorities the legacy {@code roles} claim may contribute; anything else is a resolver bug. */
    private static final Set<String> LEGACY = Set.of("ADMIN", "OWNER", "AGENT");

    /** The token's legacy authorities kept during the migration; empty for a principal without them. */
    @Getter(AccessLevel.NONE)
    private final Set<String> legacyAuthorities;

    /**
     * @param principal   the identity from the token or the API key; must carry a non-blank id
     * @param credentials the verified token (a {@code Jwt}) or null for an API key
     * @param access      the resolved access
     */
    public AccessAuthentication(AuthPrincipal principal, Object credentials, Access access) {
        this(principal, credentials, access, List.of());
    }

    /**
     * @param principal         the identity from the token or the API key; must carry a non-blank id
     * @param credentials       the verified token (a {@code Jwt}) or null for an API key
     * @param access            the resolved access
     * @param legacyAuthorities the token's legacy authorities ({@code ADMIN}, {@code OWNER}, {@code AGENT}),
     *                          kept alongside the catalogue ones until every check uses the catalogue
     * @throws IllegalArgumentException for a legacy authority outside {@code ADMIN}, {@code OWNER}, {@code AGENT},
     *                                  so the {@code roles} claim can never grant a catalogue permission
     */
    public AccessAuthentication(AuthPrincipal principal, Object credentials, Access access,
                                Collection<String> legacyAuthorities) {
        super(authoritiesOf(Objects.requireNonNull(access, "access"),
                Objects.requireNonNull(legacyAuthorities, "legacyAuthorities")).stream()
                .map(SimpleGrantedAuthority::new)
                .toList());
        this.principal = Objects.requireNonNull(principal, "principal");
        if (!StringUtils.hasText(principal.getId())) {
            throw new IllegalArgumentException("principal has no id");
        }
        this.credentials = credentials;
        this.access = access;
        this.legacyAuthorities = Set.copyOf(legacyAuthorities);
        setAuthenticated(true);
    }

    /**
     * An External API key's authentication: the key's own access, its stored owner as the principal (so services
     * act as that person, as today), no token. A key carries no legacy role ({@code ADMIN}, {@code OWNER}): those
     * imply a person, and a key must never pass {@code @StaffOnly}; its checks are the catalogue permissions and
     * {@code API_KEY} alone.
     *
     * @throws IllegalArgumentException when {@code access} is not an API key's
     */
    public static AccessAuthentication forApiKey(String ownerId, String tenantId, Access.WithRole access) {
        if (access.type() != PrincipalType.API_KEY) {
            throw new IllegalArgumentException("not an API key's access: " + access.type());
        }
        AuthPrincipal owner = AuthPrincipal.builder()
                .id(ownerId)
                .tenantId(tenantId)
                .roles(List.of())
                .scopes(List.of())
                .actorType(ActorType.ADMIN)
                .build();
        return new AccessAuthentication(owner, null, access, List.of());
    }

    /** The catalogue authorities of {@code access}, then the legacy ones not already among them. */
    private static Set<String> authoritiesOf(Access access, Collection<String> legacyAuthorities) {
        for (String legacy : legacyAuthorities) {
            if (!LEGACY.contains(legacy)) {
                throw new IllegalArgumentException("not a legacy authority: " + legacy);
            }
        }
        Set<String> authorities = new LinkedHashSet<>(access.authorities());
        authorities.addAll(legacyAuthorities);
        return authorities;
    }

    /** Rebuilds a deserialized copy through the constructor, so its authorities are derived again from access. */
    @Serial
    private Object readResolve() {
        return new AccessAuthentication(principal, null, access, legacyAuthorities);
    }

    @Override
    public String getName() {
        return principal.getId();
    }
}
