package com.openframe.security.access;

import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Objects;

/**
 * The authenticated request: who it is ({@link AuthPrincipal}, as today) and what it may do ({@link Access}).
 * Its authorities come from {@link Access#authorities()}, so every check is a standard {@code hasAuthority}.
 *
 * <p>Built once per request by the authentication converter from a cached lookup; services read it with
 * {@code @AuthenticationPrincipal AuthPrincipal} or through {@link #getAccess()}, never to decide a level by
 * hand.
 */
public class AccessAuthentication extends AbstractAuthenticationToken {

    private final AuthPrincipal principal;
    private final transient Object credentials;
    private final Access access;

    /**
     * @param principal   the identity from the token or the API key
     * @param credentials the verified token (a {@code Jwt}) or null for an API key
     * @param access      the resolved access
     */
    public AccessAuthentication(AuthPrincipal principal, Object credentials, Access access) {
        super(Objects.requireNonNull(access, "access").authorities().stream()
                .map(SimpleGrantedAuthority::new)
                .toList());
        this.principal = Objects.requireNonNull(principal, "principal");
        this.credentials = credentials;
        this.access = access;
        setAuthenticated(true);
    }

    @Override
    public AuthPrincipal getPrincipal() {
        return principal;
    }

    @Override
    public Object getCredentials() {
        return credentials;
    }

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
