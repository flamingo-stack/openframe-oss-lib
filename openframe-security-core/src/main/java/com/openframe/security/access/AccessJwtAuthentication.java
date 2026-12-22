package com.openframe.security.access;

import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.io.Serial;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A token's authentication with its resolved {@link Access}. The principal stays the {@code Jwt}, so code that
 * reads the token keeps working. Authorities: the token's scopes and factors, today's roles derived from the access
 * ({@link LegacyRoles}, never the raw claim), and the catalogue ones. Final and without {@code toBuilder()}, so
 * Spring Security never rebuilds it as a plain token without the access.
 */
@Getter
public final class AccessJwtAuthentication extends JwtAuthenticationToken implements HasAccess {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final String SCOPE_PREFIX = "SCOPE_";

    private final Access access;

    /** @param legacy the token as today's converter authenticates it; its {@code roles} authorities are dropped */
    public AccessJwtAuthentication(JwtAuthenticationToken legacy, Access access) {
        this(legacy, access, "");
    }

    /**
     * For a chain whose role checks carry a prefix: the gateway's {@code hasRole("ADMIN")} reads
     * {@code ROLE_ADMIN}. The catalogue authorities never carry it.
     *
     * @param legacy     the token as today's converter authenticates it; its role authorities are dropped
     * @param rolePrefix prepended to the legacy roles derived from the access, e.g. {@code ROLE_}
     */
    public AccessJwtAuthentication(JwtAuthenticationToken legacy, Access access, String rolePrefix) {
        super(legacy.getToken(),
                authoritiesOf(legacy, Objects.requireNonNull(access, "access"), Objects.requireNonNull(rolePrefix)),
                legacy.getName());
        this.access = access;
    }

    private static Collection<GrantedAuthority> authoritiesOf(JwtAuthenticationToken legacy, Access access,
                                                              String rolePrefix) {
        Map<String, GrantedAuthority> authorities = new LinkedHashMap<>();
        legacy.getAuthorities().stream()
                .filter(AccessJwtAuthentication::isScopeOrFactor)
                .forEach(authority -> authorities.putIfAbsent(authority.getAuthority(), authority));
        LegacyRoles.of(access).stream()
                .map(role -> rolePrefix + role)
                .forEach(role -> authorities.putIfAbsent(role, new SimpleGrantedAuthority(role)));
        access.authorities().forEach(name -> authorities.putIfAbsent(name, new SimpleGrantedAuthority(name)));
        return authorities.values();
    }

    /** What the token itself proves: its scopes and how it was presented; never a role. */
    private static boolean isScopeOrFactor(GrantedAuthority authority) {
        return authority instanceof FactorGrantedAuthority
                || (authority.getAuthority() != null && authority.getAuthority().startsWith(SCOPE_PREFIX));
    }

    @Override
    public boolean equals(Object other) {
        return super.equals(other) && other instanceof AccessJwtAuthentication that && access.equals(that.access);
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + access.hashCode();
    }
}
