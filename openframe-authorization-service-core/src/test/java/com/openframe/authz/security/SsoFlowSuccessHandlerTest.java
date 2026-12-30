package com.openframe.authz.security;

import com.openframe.authz.security.AuthAudit.SignIn;
import com.openframe.authz.security.flow.LoginSsoHandler;
import com.openframe.authz.security.flow.SsoFlowHandler;
import com.openframe.authz.web.AuthStateUtils;
import com.openframe.authz.service.sso.SsoOidcUserService;
import com.openframe.authz.service.sso.apple.AppleWebTokenCapture;
import com.openframe.authz.web.AuthErrorResponder;
import com.openframe.core.constants.SsoFlowCookieNames;
import com.openframe.core.exception.AuthFlowException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.Authentication;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.openframe.authz.support.SsoTestFixtures.authentication;
import static com.openframe.authz.support.SsoTestFixtures.oidcUser;
import static com.openframe.core.exception.AuthErrorCode.EMAIL_NOT_VERIFIED;
import static com.openframe.core.exception.AuthErrorCode.ORGANIZATION_SSO_REQUIRED;
import static com.openframe.core.exception.AuthErrorCode.REGISTRATION_FAILED;
import static com.openframe.core.exception.AuthErrorCode.SSO_LOGIN_FAILED;
import static com.openframe.core.exception.AuthErrorCode.SSO_SESSION_EXPIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SsoFlowSuccessHandlerTest {

    @Mock
    private AuthErrorResponder authErrorResponder;
    @Mock
    private SsoOidcUserService ssoOidcUserService;
    @Mock
    private AppleWebTokenCapture appleWebTokenCapture;
    @Mock
    private MicrosoftLoginEmailGate microsoftLoginEmailGate;
    @Mock
    private SsoIdentityCapture ssoIdentityCapture;
    @Mock
    private AuthAudit authAudit;
    @Mock
    private SignIn signIn;
    @Mock
    private LoginSsoHandler loginSsoHandler;

    private RecordingHandler inviteHandler;
    private RecordingHandler loginHandler;
    private SsoFlowSuccessHandler successHandler;

    private final Authentication authentication = authentication("google", oidcUser(Map.of("email", "a@acme.com")));
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach
    void setUp() {
        inviteHandler = new RecordingHandler(SsoFlowCookieNames.OF_SSO_INVITE, "invite-state");
        loginHandler = new RecordingHandler(SsoFlowCookieNames.OF_SSO_LOGIN, "login-state");
        successHandler = new SsoFlowSuccessHandler(List.of(loginHandler, inviteHandler), authErrorResponder,
                appleWebTokenCapture, microsoftLoginEmailGate, ssoIdentityCapture, ssoOidcUserService, authAudit);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest callback(String state, Cookie... cookies) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        if (state != null) {
            request.setParameter("state", state);
        }
        if (cookies.length > 0) {
            request.setCookies(cookies);
        }
        return request;
    }

    @Test
    void shouldDispatchByEchoedStateNotByCookiePresence() throws Exception {
        MockHttpServletRequest request = callback("invite-state",
                new Cookie(SsoFlowCookieNames.OF_SSO_LOGIN, "stale"),
                new Cookie(SsoFlowCookieNames.OF_SSO_INVITE, "current"));

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertThat(inviteHandler.handled).isTrue();
        assertThat(loginHandler.handled).isFalse();
        verify(appleWebTokenCapture).captureIfApple(request, authentication);
        verify(ssoOidcUserService, never()).autoProvisionForTenantLogin(any());
    }

    @Test
    void shouldRejectCallbackWhoseStateMatchesNoFlowCookie() throws Exception {
        MockHttpServletRequest request = callback("replayed-state", new Cookie(SsoFlowCookieNames.OF_SSO_LOGIN, "stale"));
        when(authAudit.signIn("google")).thenReturn(signIn);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertThat(inviteHandler.handled || loginHandler.handled).isFalse();
        assertThat(clearedCookies()).containsExactlyInAnyOrderElementsOf(flowCookiesAndSessionCookie());
        verify(authErrorResponder).send(eq(response), eq(request), eq("sso-flow-state-mismatch"), any(AuthFlowException.class), eq(SSO_SESSION_EXPIRED));
        verify(ssoIdentityCapture, never()).capture(any());
    }

    @Test
    void shouldTreatMissingStateWithFlowCookieAsMismatch() throws Exception {
        MockHttpServletRequest request = callback(null, new Cookie(SsoFlowCookieNames.OF_SSO_INVITE, "current"));
        when(authAudit.signIn("google")).thenReturn(signIn);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertThat(inviteHandler.handled).isFalse();
        verify(authErrorResponder).send(eq(response), eq(request), eq("sso-flow-state-mismatch"), any(AuthFlowException.class), eq(SSO_SESSION_EXPIRED));
    }

    @Test
    void shouldRunGateThenCapturesForPlainLoginWithoutFlowCookie() throws Exception {
        MockHttpServletRequest request = callback("spring-state");
        when(authAudit.signIn("google")).thenReturn(signIn);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        InOrder order = inOrder(microsoftLoginEmailGate, ssoOidcUserService, appleWebTokenCapture, ssoIdentityCapture);
        order.verify(microsoftLoginEmailGate).require(authentication);
        order.verify(ssoOidcUserService).autoProvisionForTenantLogin(authentication);
        order.verify(appleWebTokenCapture).captureIfApple(request, authentication);
        order.verify(ssoIdentityCapture).capture(authentication);
        assertThat(response.getRedirectedUrl()).isEqualTo("/");
    }

    @Test
    void shouldStopPlainLoginRejectedByMicrosoftGate() throws Exception {
        MockHttpServletRequest request = callback("spring-state");
        when(authAudit.signIn("google")).thenReturn(signIn);
        doThrow(new AuthFlowException(EMAIL_NOT_VERIFIED, "not verified")).when(microsoftLoginEmailGate).require(authentication);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        verify(authErrorResponder).recordSignInFailure(any(), eq(EMAIL_NOT_VERIFIED), eq(signIn));
        verify(authErrorResponder).send(eq(response), eq(request), eq("sso-login-unverified-email"), any(), eq(EMAIL_NOT_VERIFIED));
        verify(ssoOidcUserService, never()).autoProvisionForTenantLogin(any());
        verify(ssoIdentityCapture, never()).capture(any());
        verify(appleWebTokenCapture, never()).captureIfApple(any(), any());
    }

    @Test
    void shouldEndPlainLoginWhenAutoProvisionIsRefused() throws Exception {
        MockHttpServletRequest request = callback("spring-state");
        when(authAudit.signIn("google")).thenReturn(signIn);
        AuthFlowException refused = new AuthFlowException(SSO_LOGIN_FAILED, "already registered elsewhere");
        doThrow(refused).when(ssoOidcUserService).autoProvisionForTenantLogin(authentication);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        verify(authErrorResponder).recordSignInFailure(refused, SSO_LOGIN_FAILED, signIn);
        verify(authErrorResponder).send(response, request, "sso-login-auto-provision", refused, SSO_LOGIN_FAILED);
        assertThat(response.getRedirectedUrl()).isNull();
        verify(ssoIdentityCapture, never()).capture(any());
        verify(appleWebTokenCapture, never()).captureIfApple(any(), any());
    }

    @Test
    void shouldClearFlowCookiesAndReportHandlerFailure() throws Exception {
        inviteHandler.failure = new IllegalStateException("Invitation expired");
        MockHttpServletRequest request = callback("invite-state", new Cookie(SsoFlowCookieNames.OF_SSO_INVITE, "c"));

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertThat(clearedCookies()).containsExactlyInAnyOrderElementsOf(flowCookiesAndSessionCookie());
        verify(authErrorResponder).send(eq(response), eq(request), eq("sso-flow-finalize"),
                eq(inviteHandler.failure), eq(REGISTRATION_FAILED));
        verify(appleWebTokenCapture, never()).captureIfApple(any(), any());
    }

    @Test
    void onAuthenticationSuccess_microsoftGateRefuses_endsTheSession() throws Exception {
        MockHttpServletRequest request = authenticatedCallback("spring-state");
        HttpSession session = request.getSession(false);
        when(authAudit.signIn("google")).thenReturn(signIn);
        doThrow(new AuthFlowException(EMAIL_NOT_VERIFIED, "not verified")).when(microsoftLoginEmailGate).require(authentication);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertSessionEnded(request, session);
    }

    @Test
    void onAuthenticationSuccess_autoProvisionRefused_endsTheSession() throws Exception {
        MockHttpServletRequest request = authenticatedCallback("spring-state");
        HttpSession session = request.getSession(false);
        when(authAudit.signIn("google")).thenReturn(signIn);
        doThrow(new AuthFlowException(SSO_LOGIN_FAILED, "already registered elsewhere"))
                .when(ssoOidcUserService).autoProvisionForTenantLogin(authentication);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertSessionEnded(request, session);
    }

    @Test
    void onAuthenticationSuccess_stateMatchesNoFlowCookie_endsTheSession() throws Exception {
        MockHttpServletRequest request = authenticatedCallback("replayed-state",
                new Cookie(SsoFlowCookieNames.OF_SSO_LOGIN, "stale"));
        HttpSession session = request.getSession(false);
        when(authAudit.signIn("google")).thenReturn(signIn);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertSessionEnded(request, session);
    }

    @Test
    void onAuthenticationSuccess_flowHandlerFails_endsTheSession() throws Exception {
        inviteHandler.failure = new IllegalStateException("Invitation expired");
        MockHttpServletRequest request = authenticatedCallback("invite-state",
                new Cookie(SsoFlowCookieNames.OF_SSO_INVITE, "c"));
        HttpSession session = request.getSession(false);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertSessionEnded(request, session);
    }

    @Test
    void onAuthenticationSuccess_microsoftGateRefuses_recordsTheRefusalBeforeEndingTheSession() throws Exception {
        MockHttpServletRequest request = authenticatedCallback("spring-state");
        when(authAudit.signIn("google")).thenReturn(signIn);
        doThrow(new AuthFlowException(EMAIL_NOT_VERIFIED, "not verified")).when(microsoftLoginEmailGate).require(authentication);
        List<Boolean> sessionAliveWhenRecorded = new ArrayList<>();
        doAnswer(_ -> sessionAliveWhenRecorded.add(request.getSession(false) != null))
                .when(authErrorResponder).recordSignInFailure(any(), any(), any());

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertThat(sessionAliveWhenRecorded).containsExactly(true);
    }

    @Test
    void onAuthenticationSuccess_stateMatchesNoFlowCookie_recordsTheResultBeforeEndingTheSession() throws Exception {
        MockHttpServletRequest request = authenticatedCallback("replayed-state",
                new Cookie(SsoFlowCookieNames.OF_SSO_LOGIN, "stale"));
        when(authAudit.signIn("google")).thenReturn(signIn);
        List<Boolean> sessionAliveWhenRecorded = new ArrayList<>();
        doAnswer(_ -> sessionAliveWhenRecorded.add(request.getSession(false) != null)).when(signIn).recordResult();

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertThat(sessionAliveWhenRecorded).containsExactly(true);
    }

    @Test
    void onAuthenticationSuccess_signInAllowed_keepsTheSession() throws Exception {
        MockHttpServletRequest request = authenticatedCallback("invite-state",
                new Cookie(SsoFlowCookieNames.OF_SSO_INVITE, "c"));
        HttpSession session = request.getSession(false);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        assertThat(SsoFlowSuccessHandler.wasRefused(request)).isFalse();
        assertThat(request.getSession(false)).isSameAs(session);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(authentication);
    }

    @Test
    void isSignIn_callbackOwnedByLoginFlow_true() {
        MockHttpServletRequest request = callback("login-state");

        assertThat(handlerOwnedByLoginFlow(request).isSignIn(request)).isTrue();
    }

    @Test
    void isSignIn_callbackOwnedByInvitationFlow_false() {
        MockHttpServletRequest request = callback("invite-state", new Cookie(SsoFlowCookieNames.OF_SSO_INVITE, "current"));

        assertThat(successHandler.isSignIn(request)).isFalse();
    }

    @Test
    void onAuthenticationSuccess_loginFlowFails_storesFailedSignIn() throws Exception {
        MockHttpServletRequest request = callback("login-state");
        SsoFlowSuccessHandler ownedByLoginFlow = handlerOwnedByLoginFlow(request);
        AuthFlowException refused = new AuthFlowException(ORGANIZATION_SSO_REQUIRED, "Your organization uses its own sign-in.");
        doThrow(refused).when(loginSsoHandler).handle(request, response, authentication);
        when(authAudit.signIn("google")).thenReturn(signIn);

        ownedByLoginFlow.onAuthenticationSuccess(request, response, authentication);

        verify(authErrorResponder).recordSignInFailure(refused, REGISTRATION_FAILED, signIn);
        verify(authErrorResponder).send(response, request, "sso-flow-finalize", refused, REGISTRATION_FAILED);
    }

    @Test
    void onAuthenticationSuccess_flowCookieOwnsNotTheReturnedState_recordsSignInResult() throws Exception {
        MockHttpServletRequest request = callback("replayed-state", new Cookie(SsoFlowCookieNames.OF_SSO_LOGIN, "stale"));
        when(authAudit.signIn("google")).thenReturn(signIn);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        verify(signIn).recordResult();
    }

    @Test
    void onAuthenticationSuccess_plainLogin_recordsSignInResultAfterAutoProvisioning() throws Exception {
        MockHttpServletRequest request = callback("spring-state");
        when(authAudit.signIn("google")).thenReturn(signIn);

        successHandler.onAuthenticationSuccess(request, response, authentication);

        InOrder order = inOrder(ssoOidcUserService, signIn);
        order.verify(ssoOidcUserService).autoProvisionForTenantLogin(authentication);
        order.verify(signIn).recordResult();
    }

    private SsoFlowSuccessHandler handlerOwnedByLoginFlow(MockHttpServletRequest request) {
        when(loginSsoHandler.matchesState(request, "login-state")).thenReturn(true);
        return new SsoFlowSuccessHandler(List.of(loginSsoHandler), authErrorResponder, appleWebTokenCapture,
                microsoftLoginEmailGate, ssoIdentityCapture, ssoOidcUserService, authAudit);
    }

    /** A callback as the login filter leaves it: the session exists and the context holds the sign-in. */
    private MockHttpServletRequest authenticatedCallback(String state, Cookie... cookies) {
        MockHttpServletRequest request = callback(state, cookies);
        request.getSession(true);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        return request;
    }

    private void assertSessionEnded(MockHttpServletRequest request, HttpSession session) {
        assertThat(SsoFlowSuccessHandler.wasRefused(request)).isTrue();
        assertThat(((MockHttpSession) session).isInvalid()).isTrue();
        assertThat(request.getSession(false)).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(clearedCookies()).contains(AuthStateUtils.JSESSIONID);
    }

    /** What a refusal expires: every flow cookie and the session cookie, nothing else. */
    private static List<String> flowCookiesAndSessionCookie() {
        List<String> expected = new ArrayList<>(SsoFlowCookieNames.ALL);
        expected.add(AuthStateUtils.JSESSIONID);
        return expected;
    }

    private List<String> clearedCookies() {
        return Arrays.stream(response.getCookies()).filter(c -> c.getMaxAge() == 0).map(Cookie::getName).toList();
    }

    /** Minimal flow handler whose cookie value is irrelevant: the state it expects is fixed. */
    private static final class RecordingHandler implements SsoFlowHandler {
        private final String cookieName;
        private final String state;
        boolean handled;
        Exception failure;

        RecordingHandler(String cookieName, String state) {
            this.cookieName = cookieName;
            this.state = state;
        }

        @Override
        public String cookieName() {
            return cookieName;
        }

        @Override
        public Optional<String> expectedState(Cookie cookie) {
            return Optional.of(state);
        }

        @Override
        public void handle(jakarta.servlet.http.HttpServletRequest request,
                           jakarta.servlet.http.HttpServletResponse response,
                           Authentication authentication) throws Exception {
            if (failure != null) {
                throw failure;
            }
            handled = true;
        }
    }
}
