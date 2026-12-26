package com.openframe.gateway.security;

import org.springframework.security.oauth2.jwt.Jwt;

public interface VerifiedTokenRefusal {

    String USER_NOT_ACTIVE = "The user is not active";

    Jwt getToken();

    String getRefusalReason();
}
