package com.openframe.security.jwt;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AgentTokenIssuers {

    private final JwtConfig jwtConfig;

    public String ofTenant(String tenantId) {
        throw new UnsupportedOperationException();
    }

    public boolean isOfTenant(String issuer) {
        throw new UnsupportedOperationException();
    }

    public String tenantIdOf(String issuer) {
        throw new UnsupportedOperationException();
    }
}
