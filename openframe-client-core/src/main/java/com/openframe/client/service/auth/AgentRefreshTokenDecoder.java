package com.openframe.client.service.auth;

import com.nimbusds.jwt.SignedJWT;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.security.interfaces.RSAPublicKey;
import java.text.ParseException;
import java.util.Objects;

@Component
@RequiredArgsConstructor
public class AgentRefreshTokenDecoder {

    private static final String NO_KEY_ID = "";
    private static final String NO_TOKEN = "";

    private final AgentTokenProperties properties;
    private final AgentTokenKeyService keyService;
    private final JwtService jwtService;

    public Jwt decode(String refreshToken) {
        String keyId = keyIdOf(refreshToken);
        if (StringUtils.hasText(keyId)) {
            return decodeWithTenantKey(refreshToken, keyId);
        }
        if (properties.getSharedKey().isAccepted()) {
            return jwtService.decodeToken(refreshToken);
        }
        throw new BadJwtException("Tokens signed with the shared key are no longer accepted");
    }

    private Jwt decodeWithTenantKey(String refreshToken, String keyId) {
        RSAPublicKey tenantKey = keyService.verificationKey(keyId);
        return NimbusJwtDecoder.withPublicKey(tenantKey).build().decode(refreshToken);
    }

    private static String keyIdOf(String token) {
        String serialized = Objects.requireNonNullElse(token, NO_TOKEN);
        try {
            String keyId = SignedJWT.parse(serialized).getHeader().getKeyID();
            return Objects.requireNonNullElse(keyId, NO_KEY_ID);
        } catch (ParseException e) {
            return NO_KEY_ID;
        }
    }
}
