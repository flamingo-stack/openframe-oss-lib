package com.openframe.security.access;

import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.util.StringUtils;

import java.io.Serial;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The authenticated request: who it is ({@link AuthPrincipal}, as today) and what it may do ({@link Access}).
 * Its authorities come from {@link Access#authorities()}, so every check is a standard {@code hasAuthority}.
 * During the migration it also carries the token's legacy authorities ({@code ADMIN}, {@code OWNER},
 * {@code AGENT}), so the checks written against them keep answering as before until they move to the catalogue.
 *
 * <p>Built once per request by the authentication converter from a cached lookup; services read it with
 * {@code @AuthenticationPrincipal AuthPrincipal} or through {@link #getAccess()}, never to decide a level by
 * hand. Serializable, so a session-backed security context can hold it; the credentials are not kept, so a
 * deserialized copy has null credentials and is not {@code equals} to the original. A deserialized copy is
 * rebuilt through the constructor, so its authorities always match its access. Do not persist it across lib
 * releases: a new area changes what Owner and Admin hold, and an old copy of them is refused.
 */
public class AccessAuthentication extends AbstractAuthenticationToken {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The identity from the token or the API key; its id is the authentication's name. */
    private final AuthPrincipal principal;

    /** The verified token (a {@code Jwt}), or null for an API key; dropped on serialization. */
    private final transient Object credentials;

    /** What the request may do and where. */
    private final Access access;

    /** The only authorities the legacy {@code roles} claim may contribute; anything else is a resolver bug. */
    private static final Set<String> LEGACY = Set.of("ADMIN", "OWNER", "AGENT");

    /** The token's legacy authorities kept during the migration; empty for a principal without them. */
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
    public AuthPrincipal getPrincipal() {
        return principal;
    }

    @Override
    public Object getCredentials() {
        return credentials;
    }

    /** The resolved access: type, role, levels and customers. */
    public Access getAccess() {
        return access;
    }

    @Override
    public String getName() {
        return principal.getId();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof AccessAuthentication other && super.equals(o)
                && principal.equals(other.principal) && access.equals(other.access);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), principal, access);
    }
}
