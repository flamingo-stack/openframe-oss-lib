package com.openframe.authz.security;

import com.openframe.authz.security.AuthAudit.SignIn;
import com.openframe.authz.security.flow.LoginSsoHandler;
import com.openframe.authz.security.flow.SsoFlowHandler;
import com.openframe.authz.service.sso.SsoOidcUserService;
import com.openframe.authz.service.sso.apple.AppleWebTokenCapture;
import com.openframe.authz.web.AuthErrorResponder;
import com.openframe.authz.web.AuthStateUtils;
import com.openframe.core.exception.AuthErrorCode;
import com.openframe.core.exception.AuthFlowException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

import static com.openframe.core.exception.AuthErrorCode.EMAIL_NOT_VERIFIED;
import static com.openframe.core.exception.AuthErrorCode.REGISTRATION_FAILED;
import static com.openframe.core.exception.AuthErrorCode.SSO_LOGIN_FAILED;
import static com.openframe.core.exception.AuthErrorCode.SSO_SESSION_EXPIRED;


/**
 * On successful OIDC login, dispatches to the {@link SsoFlowHandler} that owns the callback —
 * tenant registration or invitation acceptance — identified by the state the provider echoed back.
 * Falls through to normal login when no SSO flow is in progress.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SsoFlowSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    private static final String SIGN_IN_REFUSED = SsoFlowSuccessHandler.class.getName() + ".refused";

    private final List<SsoFlowHandler> flowHandlers;
    private final AuthErrorResponder authErrorResponder;
    private final AppleWebTokenCapture appleWebTokenCapture;
    private final MicrosoftLoginEmailGate microsoftLoginEmailGate;
    private final SsoIdentityCapture ssoIdentityCapture;
    private final SsoOidcUserService ssoOidcUserService;
    private final AuthAudit authAudit;

    /** Tells whether this SSO callback is a sign-in, and not an invitation accept */
    public boolean isSignIn(HttpServletRequest request) {
        SsoFlowHandler owner = ownerOf(request);
        return owner == null || owner instanceof LoginSsoHandler;
    }

    /** Tells whether this handler refused the sign-in of this request and ended its session */
    public static boolean wasRefused(HttpServletRequest request) {
        Object refused = request.getAttribute(SIGN_IN_REFUSED);
        return Boolean.TRUE.equals(refused);
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        SsoFlowHandler handler = ownerOf(request);
        String provider = AuthAudit.providerOf(authentication);

        if (handler == null) {
            SignIn signIn = authAudit.signIn(provider);
            if (flowHandlers.stream().noneMatch(h -> h.isActivated(request))) {
                try {
                    microsoftLoginEmailGate.require(authentication);
                } catch (IllegalStateException e) {
                    refuseSignIn(request, response, "sso-login-unverified-email", e, EMAIL_NOT_VERIFIED, signIn);
                    return;
                }
                // Only a plain login may auto-provision: an invitation or registration callback
                // creates its own user, and provisioning the IdP email alongside it would mint a
                // second account that skips that flow's rules (switch-tenant, consent gate). Only a
                // policy refusal ends the login here; other provisioning failures are logged inside.
                try {
                    ssoOidcUserService.autoProvisionForTenantLogin(authentication);
                } catch (AuthFlowException e) {
                    refuseSignIn(request, response, "sso-login-auto-provision", e, SSO_LOGIN_FAILED, signIn);
                    return;
                }
                signIn.recordResult();
                super.onAuthenticationSuccess(request, response, authentication);
                appleWebTokenCapture.captureIfApple(request, authentication);
                ssoIdentityCapture.capture(authentication);
                return;
            }
            // A flow cookie is present but none owns this state: a stale cookie from an abandoned flow,
            // an expired or tampered payload, or a replayed callback. Drop the leftovers so they
            // cannot also steal the next attempt.
            AuthStateUtils.clearSsoFlowCookies(response);
            signIn.recordResult();
            endRefusedSignIn(request, response);
            authErrorResponder.send(response, request, "sso-flow-state-mismatch",
                    new AuthFlowException(SSO_SESSION_EXPIRED, "SSO session expired. Please try again."),
                    SSO_SESSION_EXPIRED);
            return;
        }

        try {
            handler.handle(request, response, authentication);
            // After the handler: flows that create the user have created it by now, so the
            // capture's lookup by the authenticated email finds the owner. The response is
            // already committed (redirect) — the capture only writes to the database.
            appleWebTokenCapture.captureIfApple(request, authentication);
        } catch (Exception e) {
            refuseFlow(handler, request, response, provider, e);
        }
    }

    /** Ends a flow its handler failed: only the login flow is a sign-in, so only it records one. */
    private void refuseFlow(SsoFlowHandler handler, HttpServletRequest request, HttpServletResponse response,
                            String provider, Exception e) throws IOException {
        AuthStateUtils.clearSsoFlowCookies(response);
        if (handler instanceof LoginSsoHandler) {
            SignIn signIn = authAudit.signIn(provider);
            refuseSignIn(request, response, "sso-flow-finalize", e, REGISTRATION_FAILED, signIn);
            return;
        }
        endRefusedSignIn(request, response);
        authErrorResponder.send(response, request, "sso-flow-finalize", e, REGISTRATION_FAILED);
    }

    /**
     * Records the refusal, ends the session and only then answers. The record comes first because
     * the audit reads the session id from the request, and the redirect last because it commits the
     * response the expiring session cookie is written to.
     */
    private void refuseSignIn(HttpServletRequest request, HttpServletResponse response, String event,
                              Exception e, AuthErrorCode fallbackCode, SignIn signIn) throws IOException {
        authErrorResponder.recordSignInFailure(e, fallbackCode, signIn);
        endRefusedSignIn(request, response);
        authErrorResponder.send(response, request, event, e, fallbackCode);
    }

    /**
     * Ends the session of a sign-in this handler refuses. The login filter saved the session as
     * authenticated before the handler ran, and the authorization endpoint issues tokens for any
     * authenticated session, so a refusal that only redirects to the error page would not stop
     * the sign-in.
     */
    private void endRefusedSignIn(HttpServletRequest request, HttpServletResponse response) {
        request.setAttribute(SIGN_IN_REFUSED, Boolean.TRUE);
        SecurityContextHolder.clearContext();
        AuthStateUtils.clearAuthState(request, response);
    }

    private SsoFlowHandler ownerOf(HttpServletRequest request) {
        String returnedState = request.getParameter("state");
        return flowHandlers.stream()
                .filter(h -> h.matchesState(request, returnedState))
                .findFirst()
                .orElse(null);
    }

}
