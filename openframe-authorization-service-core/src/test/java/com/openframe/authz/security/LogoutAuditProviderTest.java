package com.openframe.authz.security;

import com.openframe.authz.security.AuthAudit.EndingSession;
import com.openframe.data.document.auth.AuthUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogoutAuditProviderTest {

    @Mock
    private AuthenticationProvider revocation;
    @Mock
    private AuthAudit authAudit;
    @InjectMocks
    private LogoutAuditProvider provider;

    @Test
    void authenticate_revocationRefusedForALiveSession_recordsNoLogout() {
        OAuth2TokenRevocationAuthenticationToken request = new OAuth2TokenRevocationAuthenticationToken(
                "refresh-1", new TestingAuthenticationToken("gateway", "secret"), "refresh_token");
        EndingSession ending = new EndingSession(AuthUser.builder().email("ada@acme.com").build(), "session-1");
        when(authAudit.sessionEndedBy("refresh-1")).thenReturn(Optional.of(ending));
        when(revocation.authenticate(request)).thenThrow(new OAuth2AuthenticationException(
                new OAuth2Error("invalid_client"), "the token belongs to another client"));

        assertThatThrownBy(() -> provider.authenticate(request))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .hasMessage("the token belongs to another client");
        verify(authAudit, never()).recordLogout(ending);
    }
}
