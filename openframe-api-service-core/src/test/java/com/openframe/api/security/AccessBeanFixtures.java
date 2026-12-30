package com.openframe.api.security;

import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.AccessRoleHierarchy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

/** Callers and the hierarchy-aware check for the authorization bean tests. */
final class AccessBeanFixtures {

    static final String CALLER = "user-1";

    private AccessBeanFixtures() {
    }

    /** {@code hasAuthority} through the real access role hierarchy. */
    static AccessCheck accessCheck() {
        return new AccessCheck(AccessRoleHierarchy.create());
    }

    /** A person's token holding {@code authorities}. */
    static Authentication person(String... authorities) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(CALLER).claim("userId", CALLER)
                .claim("roles", List.of()).build();
        return new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(authorities));
    }

    /** A device's token. */
    static Authentication device() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("machine-1")
                .claim("roles", List.of("AGENT")).build();
        return new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("AGENT"));
    }
}
