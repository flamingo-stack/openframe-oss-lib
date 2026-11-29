package com.openframe.authz.config;

import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.AuthAudit.SignIn;
import com.openframe.authz.security.SsoFlowSuccessHandler;
import com.openframe.authz.web.AuthErrorResponder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

import static com.openframe.core.exception.AuthErrorCode.SSO_LOGIN_FAILED;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OAuth2LoginFailureHandlerTest {

    @Mock
    private AuthErrorResponder authErrorResponder;
    @Mock
    private AuthAudit authAudit;
    @Mock
    private SsoFlowSuccessHandler ssoFlowSuccessHandler;
    @Mock
    private SignIn signIn;

    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sas/login/oauth2/code/google");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final OAuth2AuthenticationException cancelled = new OAuth2AuthenticationException("access_denied");

    @Test
    void onAuthenticationFailure_callbackOfASignIn_storesTheFailedSignInOfTheCallbackProvider() throws Exception {
        when(ssoFlowSuccessHandler.isSignIn(request)).thenReturn(true);
        when(authAudit.ssoSignIn("google")).thenReturn(signIn);

        handler().onAuthenticationFailure(request, response, cancelled);

        verify(authErrorResponder).sendSignInFailure(response, request, "oauth2-login", cancelled, SSO_LOGIN_FAILED,
                signIn);
    }

    @Test
    void onAuthenticationFailure_callbackOfAnotherFlow_answersWithoutAFailedSignIn() throws Exception {
        when(ssoFlowSuccessHandler.isSignIn(request)).thenReturn(false);

        handler().onAuthenticationFailure(request, response, cancelled);

        verify(authErrorResponder).send(response, request, "oauth2-login", cancelled, SSO_LOGIN_FAILED);
        verifyNoInteractions(authAudit);
    }

    private AuthenticationFailureHandler handler() {
        return new SecurityConfig().oauth2LoginFailureHandler(authErrorResponder, authAudit, ssoFlowSuccessHandler);
    }
}
