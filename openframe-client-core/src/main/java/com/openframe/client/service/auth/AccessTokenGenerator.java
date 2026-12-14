package com.openframe.client.service.auth;

import com.openframe.data.document.oauth.OAuthClient;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class AccessTokenGenerator {

    private static final String TOKEN_TYPE = "Bearer";

    private final AgentTokenSigner tokenSigner;
    @Getter
    private final int expirationSeconds;

    public AccessTokenGenerator(
            AgentTokenSigner tokenSigner,
            @Value("${security.oauth2.token.access.expiration-seconds}") int expirationSeconds
    ) {
        this.tokenSigner = tokenSigner;
        this.expirationSeconds = expirationSeconds;
    }

    public String generate(OAuthClient client, String grantType) {
        JwtClaimsSet claims = buildClaims(client, grantType);
        return tokenSigner.sign(claims);
    }

    private JwtClaimsSet buildClaims(OAuthClient client, String grantType) {
        String issuer = tokenSigner.issuer();
        return JwtClaimsSet.builder()
                .issuer(issuer)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(expirationSeconds))
                .subject(client.getClientId())
                .claim("machine_id", client.getMachineId())
                .claim("grant_type", grantType)
                .claim("roles", client.getRoles())
                .build();
    }

}
