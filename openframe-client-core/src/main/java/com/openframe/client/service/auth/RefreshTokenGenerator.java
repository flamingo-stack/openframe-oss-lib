package com.openframe.client.service.auth;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class RefreshTokenGenerator {

    private final AgentTokenSigner tokenSigner;
    private int expirationSeconds;
    @Getter
    private long maxRefreshCount;

    public RefreshTokenGenerator(
            AgentTokenSigner tokenSigner,
            @Value("${security.oauth2.token.refresh.expiration-seconds}") int expirationSeconds,
            @Value("${security.oauth2.token.refresh.max-refresh-count}") int maxRefreshCount
    ) {
        this.tokenSigner = tokenSigner;
        this.expirationSeconds = expirationSeconds;
        this.maxRefreshCount = maxRefreshCount;
    }

    public String generate(String clientId) {
        JwtClaimsSet claims = buildClaims(clientId);
        return tokenSigner.sign(claims);
    }

    private JwtClaimsSet buildClaims(String clientId) {
        return JwtClaimsSet.builder()
                .subject(clientId)
                .claim("refresh_count", 0L)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(expirationSeconds))
                .build();
    }

    public String generateNext(String clientId, long refreshCount) {
        JwtClaimsSet claims = buildNextTokenClaims(clientId, refreshCount);
        return tokenSigner.sign(claims);
    }

    private JwtClaimsSet buildNextTokenClaims(String clientId, long refreshCount) {
        return JwtClaimsSet.builder()
                .subject(clientId)
                .claim("refresh_count", refreshCount + 1)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(expirationSeconds))
                .build();
    }

}
