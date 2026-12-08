package com.openframe.authz.security;

import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.data.document.auth.SsoIdentity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.util.Map;
import java.util.Optional;

import static com.openframe.authz.support.SsoTestFixtures.authentication;
import static com.openframe.authz.support.SsoTestFixtures.oidcUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SsoAcceptorResolverTest {

    @Mock
    private EmailTrustPolicy emailTrustPolicy;
    @Mock
    private SsoIdentityService ssoIdentityService;
    @InjectMocks
    private SsoAcceptorResolver resolver;

    private final OidcUser ada = oidcUser(Map.of("email", "ada@acme.com", "sub", "sub-1"));

    @Test
    void resolve_trustedEmailAndLinkedIdentity_carriesBoth() {
        SsoIdentity link = SsoIdentity.builder().userId("u-1").build();
        when(emailTrustPolicy.emailTrustedForRouting("google", ada.getClaims())).thenReturn(true);
        when(ssoIdentityService.findLink("google", ada.getClaims())).thenReturn(Optional.of(link));

        assertThat(resolver.resolve(authentication("google", ada)))
                .isEqualTo(new SsoAcceptor("ada@acme.com", true, "u-1"));
    }

    @Test
    void resolve_untrustedEmailAndNoLink_provesNothing() {
        when(emailTrustPolicy.emailTrustedForRouting("microsoft", ada.getClaims())).thenReturn(false);
        when(ssoIdentityService.findLink("microsoft", ada.getClaims())).thenReturn(Optional.empty());

        assertThat(resolver.resolve(authentication("microsoft", ada)))
                .isEqualTo(new SsoAcceptor("ada@acme.com", false, null));
    }

    @Test
    void resolve_notAnSsoSignIn_provesNothing() {
        var passwordSignIn = new UsernamePasswordAuthenticationToken("ada@acme.com", "n/a");

        assertThat(resolver.resolve(passwordSignIn)).isEqualTo(new SsoAcceptor("ada@acme.com", false, null));
        verifyNoInteractions(emailTrustPolicy, ssoIdentityService);
    }
}
