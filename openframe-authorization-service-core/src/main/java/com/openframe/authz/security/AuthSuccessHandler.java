package com.openframe.authz.security;

import com.openframe.audit.AuditScope;
import com.openframe.authz.security.AuthAudit.ParentSignIn;
import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.service.auth.strategy.SsoProviderRegistry;
import com.openframe.authz.service.user.UserService;
import com.openframe.authz.util.SsoAuthentication;
import com.openframe.authz.web.ClientIp;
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
 * 1) Updates user's lastLogin timestamp on any successful authentication
 * 2) Delegates to the SSO flow success handler so registration and invitation flows continue
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    private final UserService userService;
    private final SsoFlowSuccessHandler ssoFlowSuccessHandler;
    private final SsoProviderRegistry ssoProviderRegistry;
    private final AuthAudit authAudit;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        String provider = AuthAudit.providerOf(authentication);
        try (AuditScope _ = signInScope(request, authentication, provider)) {
            stampLastLogin(request, authentication, provider);
            ssoFlowSuccessHandler.onAuthenticationSuccess(request, response, authentication);
        }
    }

    private AuditScope signInScope(HttpServletRequest request, Authentication authentication, String provider) {
        if (!ssoFlowSuccessHandler.isSignIn(request)) {
            return () -> { };
        }
        ParentSignIn signIn = authAudit.startSignIn(provider);
        signIn.setEmail(SsoAuthentication.email(authentication));
        return signIn;
    }

    private void stampLastLogin(HttpServletRequest request, Authentication authentication, String provider) {
        try {
            String tenantId = TenantContext.getTenantId();
            String email = SsoAuthentication.email(authentication);
            log.info("Login success email={} tenantId={} provider={} ip={} ua={}", email, tenantId, provider,
                    ClientIp.of(request), request.getHeader(HttpHeaders.USER_AGENT));
            if (tenantId != null && StringUtils.hasText(email)) {
                userService.touchLastLogin(email, tenantId);
                maybeMarkEmailVerifiedFromSso(authentication, tenantId, email);
            }
        } catch (Exception e) {
            log.warn("Failed to update lastLogin on authentication success", e);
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
