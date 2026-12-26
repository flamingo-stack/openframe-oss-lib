package com.openframe.gateway.security;

import lombok.Getter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

@Getter
public class RevokedTokenException extends InvalidBearerTokenException implements VerifiedTokenRefusal {

    private final Jwt token;
    private final String refusalReason;

    public RevokedTokenException(Jwt token, String refusalReason) {
        super("Token has been revoked");
        this.token = token;
        this.refusalReason = refusalReason;
    }
}
