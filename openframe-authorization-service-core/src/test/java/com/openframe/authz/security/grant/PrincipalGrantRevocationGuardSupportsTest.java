package com.openframe.authz.security.grant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrincipalGrantRevocationGuardSupportsTest {

    @Mock
    private AuthenticationProvider delegate;
    @Mock
    private OAuth2AuthorizationService authorizationService;

    private PrincipalGrantRevocationGuard guard;

    @BeforeEach
    void setUp() {
        List<PrincipalGrant> noGrants = List.of();
        PrincipalGrants principalGrants = new PrincipalGrants(noGrants);
        guard = new PrincipalGrantRevocationGuard(delegate, authorizationService, principalGrants);
    }

    @Test
    void supports_delegateDoesNotSupportTheClass_false() {
        // setup
        when(delegate.supports(UsernamePasswordAuthenticationToken.class)).thenReturn(false);

        // execution
        boolean supported = guard.supports(UsernamePasswordAuthenticationToken.class);

        // verifications
        assertThat(supported).isFalse();
    }
}
