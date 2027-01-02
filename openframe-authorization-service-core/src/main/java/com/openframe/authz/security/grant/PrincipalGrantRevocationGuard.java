package com.openframe.authz.security.grant;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;

import java.util.List;
import java.util.Optional;

@Slf4j
@RequiredArgsConstructor
public class PrincipalGrantRevocationGuard implements AuthenticationProvider {

    private static final List<OAuth2TokenType> HINTED_TYPES =
            List.of(OAuth2TokenType.REFRESH_TOKEN, OAuth2TokenType.ACCESS_TOKEN);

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
        return findSession(revocation)
                .filter(principalGrants::startedWithOne)
                .isPresent();
    }

    private Optional<OAuth2Authorization> findSession(OAuth2TokenRevocationAuthenticationToken revocation) {
        String token = revocation.getToken();
        String hint = revocation.getTokenTypeHint();
        return hintedTypeOf(hint)
                .map(hinted -> authorizationService.findByToken(token, hinted))
                .or(() -> findWithoutHint(token));
    }

    private Optional<OAuth2Authorization> findWithoutHint(String token) {
        OAuth2Authorization session = authorizationService.findByToken(token, null);
        return Optional.ofNullable(session);
    }

    private static Optional<OAuth2TokenType> hintedTypeOf(String hint) {
        return HINTED_TYPES.stream()
                .filter(type -> type.getValue().equals(hint))
                .findFirst();
    }
}
