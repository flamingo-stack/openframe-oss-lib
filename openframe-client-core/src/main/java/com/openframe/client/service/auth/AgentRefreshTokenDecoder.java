package com.openframe.client.service.auth;

import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AgentRefreshTokenDecoder {

    private final AgentTokenProperties properties;
    private final AgentTokenKeyService keyService;
    private final JwtService jwtService;

    public Jwt decode(String refreshToken) {
        throw new UnsupportedOperationException();
    }
}
