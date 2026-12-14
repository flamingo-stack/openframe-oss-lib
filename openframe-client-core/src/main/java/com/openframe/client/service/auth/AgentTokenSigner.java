package com.openframe.client.service.auth;

import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AgentTokenSigner {

    private final AgentTokenProperties properties;
    private final AgentTokenIssuers issuers;
    private final AgentTokenKeyService keyService;
    private final TenantIdProvider tenantIdProvider;
    private final JwtService jwtService;

    public String issuer() {
        throw new UnsupportedOperationException();
    }

    public String sign(JwtClaimsSet claims) {
        throw new UnsupportedOperationException();
    }
}
