package com.openframe.authz.security;

import com.openframe.audit.AuditScope;
import com.openframe.authz.security.AuthAudit.ParentSignIn;
import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.metrics.PasswordLoginMetrics;
import com.openframe.authz.service.auth.strategy.SsoProviderRegistry;
import com.openframe.authz.service.user.UserService;
import com.openframe.authz.util.SsoAuthentication;
import com.openframe.authz.web.ClientIp;
import com.openframe.authz.web.RecaptchaSessionCookie;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.Locale;

import com.openframe.authz.util.OidcUserUtils;

/**
 * Authentication success handler that:
 * 1) Delegates to the SSO flow success handler so registration and invitation flows continue
 * 2) Updates user's lastLogin timestamp, unless that handler refused the sign-in
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    private static final String NOT_PASSWORD_LOGIN = "n/a";
    private static final String NOT_RECORDED = "unknown";

    private final UserService userService;
    private final SsoFlowSuccessHandler ssoFlowSuccessHandler;
    private final SsoProviderRegistry ssoProviderRegistry;
    private final AuthAudit authAudit;
    private final PasswordLoginMetrics passwordLoginMetrics;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        String provider = AuthAudit.providerOf(authentication);
        String email = SsoAuthentication.email(authentication);
        try (AuditScope _ = signInScope(request, provider, email)) {
            ssoFlowSuccessHandler.onAuthenticationSuccess(request, response, authentication);
            stampLastLoginUnlessRefused(request, authentication, provider, email);
        }
    }

    private AuditScope signInScope(HttpServletRequest request, String provider, String email) {
        if (!ssoFlowSuccessHandler.isSignIn(request)) {
            return () -> { };
        }
        ParentSignIn signIn = authAudit.startSignIn(provider);
        signIn.setEmail(email);
        return signIn;
    }

    /** Runs after the flow handler: a sign-in it refused must not change the matched account. */
    private void stampLastLoginUnlessRefused(HttpServletRequest request, Authentication authentication,
                                             String provider, String email) {
        if (!SsoFlowSuccessHandler.wasRefused(request)) {
            stampLastLogin(request, authentication, provider, email);
        }
    }

    private void stampLastLogin(HttpServletRequest request, Authentication authentication, String provider,
                                String email) {
        try {
            String tenantId = TenantContext.getTenantId();
            String recaptchaSession = recordRecaptchaSession(request, authentication);
            log.info("Login success email={} tenantId={} provider={} ip={} ua={} recaptchaSession={}", email, tenantId,
                    provider, ClientIp.of(request), request.getHeader(HttpHeaders.USER_AGENT), recaptchaSession);
            if (tenantId != null && StringUtils.hasText(email)) {
                userService.touchLastLogin(email, tenantId);
                maybeMarkEmailVerifiedFromSso(authentication, tenantId, email);
            }
        } catch (Exception e) {
            log.warn("Failed to update lastLogin on authentication success", e);
        }
    }

    private String recordRecaptchaSession(HttpServletRequest request, Authentication authentication) {
        if (authentication instanceof OAuth2AuthenticationToken) {
            return NOT_PASSWORD_LOGIN;
        }
        try {
            boolean recaptchaSessionPresent = RecaptchaSessionCookie.presentIn(request);
            return passwordLoginMetrics.recordSucceeded(recaptchaSessionPresent);
        } catch (RuntimeException e) {
            log.warn("Failed to record the reCAPTCHA session state of a password login", e);
            return NOT_RECORDED;
        }
    }

    private void maybeMarkEmailVerifiedFromSso(Authentication authentication, String tenantId, String email) {
        if (!(authentication instanceof OAuth2AuthenticationToken oauth2)) {
            return;
        }
        String provider = oauth2.getAuthorizedClientRegistrationId();
        if (!ssoProviderRegistry.isSupported(provider)) {
            return;
        }

        // Best practice: only mark verified if the IdP asserts it (when claim is present).
        // Google typically provides email_verified. Microsoft may omit it; we treat omission as verified for trusted providers.
        if (authentication.getPrincipal() instanceof OidcUser oidcUser
                && !OidcUserUtils.emailVerifiedClaimAllows(oidcUser)) {
            return;
        }

        userService.findActiveByEmailAndTenant(email.trim().toLowerCase(Locale.ROOT), tenantId)
                .ifPresent(u -> userService.markEmailVerified(u.getId(), provider));
    }
}
