package com.openframe.authz.security;

import com.openframe.authz.security.AuthAudit.EndingSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;

import java.util.Optional;

@RequiredArgsConstructor
public class LogoutAuditProvider implements AuthenticationProvider {

    private final AuthenticationProvider revocation;
    private final AuthAudit authAudit;

    @Override
    public Authentication authenticate(Authentication authentication) {
        String token = ((OAuth2TokenRevocationAuthenticationToken) authentication).getToken();
        Optional<EndingSession> ending = authAudit.sessionEndedBy(token);
        Authentication revoked = revocation.authenticate(authentication);
        ending.ifPresent(authAudit::recordLogout);
        return revoked;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return revocation.supports(authentication);
    }
}
