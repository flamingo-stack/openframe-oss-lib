package com.openframe.authz.security.grant;

import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

public interface PrincipalGrant {

    boolean owns(AuthorizationGrantType grantType);

    void customize(JwtEncodingContext context, String tenantId);
}
