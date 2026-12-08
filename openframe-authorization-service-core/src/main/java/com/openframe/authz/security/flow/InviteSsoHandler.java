package com.openframe.authz.security.flow;

import com.openframe.core.constants.SsoFlowCookieNames;

import com.openframe.authz.dto.InvitationRegistrationRequest;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.SessionPrincipalBinder;
import com.openframe.authz.security.SsoAcceptor;
import com.openframe.authz.security.SsoAcceptorResolver;
import com.openframe.authz.security.SsoCookieCodec;
import com.openframe.authz.security.SsoInviteCookiePayload;
import com.openframe.authz.service.user.InvitationRegistrationService;
import com.openframe.authz.service.user.UserService;
import com.openframe.authz.util.SsoAuthentication;
import com.openframe.core.exception.AuthFlowException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Optional;

import static com.openframe.authz.security.SsoRegistrationConstants.SESSION_ATTR_JOIN_INVITE_ID;
import static com.openframe.authz.util.OidcUserUtils.resolvePictureUrl;
import static com.openframe.core.exception.AuthErrorCode.SSO_SESSION_INVALID;

@Component
@RequiredArgsConstructor
public class InviteSsoHandler implements SsoFlowHandler {

    private final SsoCookieCodec ssoCookieCodec;
    private final InvitationRegistrationService invitationRegistrationService;
    private final SessionPrincipalBinder sessionPrincipalBinder;
    private final SsoAcceptorResolver ssoAcceptorResolver;
    private final UserService userService;
    private final AuthAudit authAudit;

    /**
     * Frontend "one last step" consent page. When set, a NEW member joining via SSO is sent here
     * to confirm the account and accept Terms before the user is created; blank keeps the old
     * create-immediately behavior. See {@code SsoJoinController}.
     */
    @org.springframework.beans.factory.annotation.Value("${openframe.sso.join-confirm-url:}")
    private String joinConfirmUrl;

    @Override
    public String cookieName() {
        return SsoFlowCookieNames.OF_SSO_INVITE;
    }

    @Override
    public Optional<String> expectedState(Cookie cookie) {
        return ssoCookieCodec.decodeInvite(cookie.getValue()).map(SsoInviteCookiePayload::s);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        Cookie cookie = requireCookie(request);
        OidcUser user = requireOidcUser(authentication);
        SsoInviteCookiePayload payload = ssoCookieCodec.decodeInvite(cookie.getValue())
                .orElseThrow(() -> new AuthFlowException(SSO_SESSION_INVALID, "SSO session is invalid. Please try again."));

        requireEmail(user); // ensure email present even if not directly used
        String providerEmail = SsoAuthentication.email(authentication);
        SsoAcceptor acceptor = ssoAcceptorResolver.resolve(authentication);

        // Consent gate: a brand-new member confirms the account + accepts Terms first. The flow
        // cookie is KEPT so SsoJoinController can finalize from the same session. Existing members
        // (re-accepting) and unconfigured environments proceed straight through.
        if (StringUtils.hasText(joinConfirmUrl)
                && invitationRegistrationService.isNewMemberJoin(payload.invitationId(), acceptor)) {
            // Bind this session to the invitation so only it can finalize (see SsoJoinController).
            request.getSession(true).setAttribute(SESSION_ATTR_JOIN_INVITE_ID, payload.invitationId());
            redirectToJoinConfirm(response, joinConfirmUrl, payload.redirectTo(), payload.authMobile());
            return;
        }

        String[] names = resolveNames(request, authentication, user);
        InvitationRegistrationRequest req = InvitationRegistrationRequest.fromSso(
                payload.invitationId(), names[0], names[1], resolvePictureUrl(user),
                Boolean.TRUE.equals(payload.switchTenant()), providerEmail);
        req.setSsoAcceptor(acceptor);

        var userCreated = invitationRegistrationService.registerByInvitation(req);
        String targetTenantId = userCreated.getTenantId();
        userService.recordSsoLogin(userCreated);
        // Sign in as the invited account, which may differ from the IdP email that accepted it.
        sessionPrincipalBinder.bind(authentication, userCreated, request, response);
        authAudit.signIn(AuthAudit.providerOf(authentication))
                .setEmail(providerEmail)
                .succeeded(userCreated);

        // Clear SSO flow cookie but KEEP session to allow OAuth continue
        clearFlowCookieAndRedirect(response, cookie, targetTenantId, payload.redirectTo(), payload.authMobile());
    }

}

