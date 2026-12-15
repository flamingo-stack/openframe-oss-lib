package com.openframe.gateway.security;

import com.openframe.security.jwt.AgentTokenIssuers;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class TenantKeyAuthentication {

    public TenantKeyAuthentication(AgentTokenIssuers agentTokenIssuers,
                                   AgentTokenKeys agentTokenKeys,
                                   ReactiveJwtAuthenticationConverter converter) {
    }

    public Mono<Authentication> authenticate(Authentication authentication) {
        return Mono.error(new UnsupportedOperationException("Not implemented yet"));
    }
}
