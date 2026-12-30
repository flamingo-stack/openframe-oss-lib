package com.openframe.gateway.security.access;

import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;

/** Tokens shaped like the auth server's and the agent's. */
final class Tokens {

    static final String TENANT = "tenant-a";
    static final String SUPER_TENANT = "super-tenant";
    static final String USER = "u-1";

    private Tokens() {
    }

    static Jwt person(String tenantId, String... roles) {
        return base(roles).subject("person@example.com").claim("userId", USER).claim("tenant_id", tenantId).build();
    }

    static Jwt device() {
        return base("AGENT").subject("machine-1").claim("machine_id", "machine-1").build();
    }

    static Jwt.Builder base(String... roles) {
        return Jwt.withTokenValue("token")
                .header("alg", "none")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .claim("scope", "openid")
                .claim("roles", List.of(roles));
    }
}
