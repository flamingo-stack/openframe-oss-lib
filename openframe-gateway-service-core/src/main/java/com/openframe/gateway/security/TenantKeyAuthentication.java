package com.openframe.gateway.security;

import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.security.jwt.AgentTokenIssuers;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtReactiveAuthenticationManager;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.text.ParseException;

@Component
public class TenantKeyAuthentication {

    private final AgentTokenIssuers agentTokenIssuers;
    private final AgentTokenKeys agentTokenKeys;
    private final JwtReactiveAuthenticationManager manager;

    public TenantKeyAuthentication(AgentTokenIssuers agentTokenIssuers,
                                   AgentTokenKeys agentTokenKeys,
                                   ReactiveJwtAuthenticationConverter converter) {
        this.agentTokenIssuers = agentTokenIssuers;
        this.agentTokenKeys = agentTokenKeys;
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder
                .withJwkSource(this::keysOfTheIssuingTenant)
                .build();
        OAuth2TokenValidator<Jwt> validator = JwtValidators.createDefault();
        decoder.setJwtValidator(validator);
        this.manager = new JwtReactiveAuthenticationManager(decoder);
        this.manager.setJwtAuthenticationConverter(converter);
    }

    public Mono<Authentication> authenticate(Authentication authentication) {
        return manager.authenticate(authentication);
    }

    private Flux<JWK> keysOfTheIssuingTenant(SignedJWT token) {
        try {
            JWTClaimsSet claims = token.getJWTClaimsSet();
            String issuer = claims.getIssuer();
            return keysOf(issuer, token);
        } catch (ParseException unreadableClaims) {
            return Flux.empty();
        }
    }

    private Flux<JWK> keysOf(String issuer, SignedJWT token) {
        if (!agentTokenIssuers.isOfTenant(issuer)) {
            return Flux.empty();
        }
        String tenantId = agentTokenIssuers.tenantIdOf(issuer);
        JWSHeader header = token.getHeader();
        String keyId = header.getKeyID();
        return agentTokenKeys.of(tenantId, keyId);
    }
}
