package com.openframe.gateway.security;

import org.springframework.security.oauth2.jwt.BadJwtException;

public class TenantTokenExpiredException extends BadJwtException {

    public TenantTokenExpiredException(String message) {
        super(message);
    }
}
