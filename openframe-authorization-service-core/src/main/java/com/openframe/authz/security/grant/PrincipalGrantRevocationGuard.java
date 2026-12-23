package com.openframe.authz.security.grant;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;

@Slf4j
@RequiredArgsConstructor
public class PrincipalGrantRevocationGuard implements AuthenticationProvider {

    private final AuthenticationProvider delegate;
    private final OAuth2AuthorizationService authorizationService;
    private final PrincipalGrants principalGrants;

    @Override
    public Authentication authenticate(Authentication authentication) {
        if (authentication instanceof OAuth2TokenRevocationAuthenticationToken revocation
                && isOfAPrincipalGrant(revocation)) {
            log.warn("Left a session untouched: it began with a grant that ends its sessions itself");
            return authentication;
        }
        return delegate.authenticate(authentication);
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return delegate.supports(authentication);
    }

    private boolean isOfAPrincipalGrant(OAuth2TokenRevocationAuthenticationToken revocation) {
        String token = revocation.getToken();
        OAuth2Authorization session = authorizationService.findByToken(token, null);
        return principalGrants.startedWithOne(session);
    }
}
