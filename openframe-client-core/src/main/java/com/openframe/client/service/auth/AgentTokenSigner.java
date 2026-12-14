package com.openframe.client.service.auth;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AgentTokenSigner {

    private static final String SHARED_KEY_ISSUER = "https://auth.openframe.com";

    private final AgentTokenProperties properties;
    private final AgentTokenIssuers issuers;
    private final AgentTokenKeyService keyService;
    private final TenantIdProvider tenantIdProvider;
    private final JwtService jwtService;

    public String issuer() {
        if (properties.getSharedKey().isSigning()) {
            return SHARED_KEY_ISSUER;
        }
        String tenantId = tenantIdProvider.getTenantId();
        return issuers.ofTenant(tenantId);
    }

    public String sign(JwtClaimsSet claims) {
        if (properties.getSharedKey().isSigning()) {
            return jwtService.generateToken(claims);
        }
        RSAKey tenantKey = keyService.signingKey();
        return signWith(tenantKey, claims);
    }

    private static String signWith(RSAKey key, JwtClaimsSet claims) {
        JWKSet keys = new JWKSet(key);
        JWKSource<SecurityContext> keySource = new ImmutableJWKSet<>(keys);
        JwtEncoder encoder = new NimbusJwtEncoder(keySource);
        String keyId = key.getKeyID();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyId).build();
        JwtEncoderParameters parameters = JwtEncoderParameters.from(header, claims);
        return encoder.encode(parameters).getTokenValue();
    }
}
