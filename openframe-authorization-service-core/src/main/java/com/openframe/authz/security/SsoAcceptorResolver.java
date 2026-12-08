package com.openframe.authz.security;

import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.util.SsoAuthentication;
import com.openframe.data.document.auth.SsoIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;

/** Reads from an SSO sign-in what it proves about the person accepting an invitation */
@Component
@RequiredArgsConstructor
public class SsoAcceptorResolver {

    private final EmailTrustPolicy emailTrustPolicy;
    private final SsoIdentityService ssoIdentityService;

    public SsoAcceptor resolve(Authentication authentication) {
        String providerEmail = SsoAuthentication.email(authentication);
        String provider = SsoAuthentication.registrationId(authentication);
        Optional<OidcUser> oidcUser = SsoAuthentication.oidcUser(authentication);
        if (provider == null || oidcUser.isEmpty()) {
            return new SsoAcceptor(providerEmail, false, null);
        }
        Map<String, Object> claims = oidcUser.get().getClaims();
        boolean emailTrusted = emailTrustPolicy.emailTrustedForRouting(provider, claims);
        String linkedUserId = ssoIdentityService.findLink(provider, claims)
                .map(SsoIdentity::getUserId)
                .orElse(null);
        return new SsoAcceptor(providerEmail, emailTrusted, linkedUserId);
    }
}
