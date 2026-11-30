package com.openframe.authz.security.grant;

import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.AuthAudit.SignIn;
import com.openframe.authz.service.sso.SignupTicketService;
import com.openframe.authz.service.sso.SignupTicketService.PendingSignup;
import com.openframe.authz.service.user.UserService;
import com.openframe.data.document.auth.AuthUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;
import org.springframework.util.StringUtils;

/**
 * Session-less mint for the mobile SSO signup: the BFF redeems a signup ticket that the
 * completion step bound to a freshly registered user. Trust comes from three things — the ticket
 * is unguessable and single-use (atomic consume), the identity it names lives server-side only,
 * and the tenant in the token-endpoint path must match the tenant the ticket was bound to.
 * Never a Spring bean — see the apple-native provider's inline-construction note.
 */
@Slf4j
public class SignupTicketGrantAuthenticationProvider extends AbstractTokenMintingGrantProvider {

    private final SignupTicketService signupTicketService;
    private final UserService userService;

    public SignupTicketGrantAuthenticationProvider(SignupTicketService signupTicketService,
                                                   UserService userService,
                                                   OAuth2AuthorizationService authorizationService,
                                                   OAuth2TokenGenerator<? extends OAuth2Token> tokenGenerator,
                                                   AuthAudit authAudit) {
        super(authorizationService, tokenGenerator, authAudit, AuthAudit.SIGNUP_TICKET);
        this.signupTicketService = signupTicketService;
        this.userService = userService;
    }

    @Override
    protected Authentication authenticate(Authentication authentication, SignIn signIn) {
        SignupTicketGrantAuthenticationToken request = (SignupTicketGrantAuthenticationToken) authentication;

        OAuth2ClientAuthenticationToken clientPrincipal = authenticatedClient(request);
        RegisteredClient registeredClient = clientPrincipal.getRegisteredClient();
        if (registeredClient == null
                || !registeredClient.getAuthorizationGrantTypes().contains(SignupTicketGrantAuthenticationToken.GRANT_TYPE)) {
            throw error(OAuth2ErrorCodes.UNAUTHORIZED_CLIENT, "Client is not authorized for the signup-ticket grant.");
        }

        String tenantId = TenantContext.getTenantId();
        if (!StringUtils.hasText(tenantId)) {
            throw error(OAuth2ErrorCodes.INVALID_REQUEST, "Tenant could not be resolved from the token endpoint path.");
        }

        PendingSignup pendingSignup = signupTicketService.consume(request.getTicket())
                .orElseThrow(() -> error(OAuth2ErrorCodes.INVALID_GRANT, "Unknown or expired signup ticket."));
        signIn.setEmail(pendingSignup.email());
        if (!pendingSignup.bound()) {
            throw error(OAuth2ErrorCodes.INVALID_GRANT, "Signup ticket has not completed registration.");
        }
        if (!tenantId.equals(pendingSignup.tenantId())) {
            log.warn("event=signup-ticket-tenant-mismatch pathTenant={} boundTenant={}", tenantId, pendingSignup.tenantId());
            throw error(OAuth2ErrorCodes.INVALID_GRANT, "Signup ticket does not belong to this tenant.");
        }

        AuthUser user = userService.findActiveById(pendingSignup.userId())
                .orElseThrow(() -> error(OAuth2ErrorCodes.INVALID_GRANT, "User is not active."));
        signIn.setAccount(user);

        userService.touchLastLogin(user.getEmail(), tenantId);

        OAuth2AccessTokenAuthenticationToken result = mintTokens(
                registeredClient, clientPrincipal, user,
                SignupTicketGrantAuthenticationToken.GRANT_TYPE, request, signIn);
        log.info("Signup ticket redeemed: tenantId={}, userId={}", tenantId, user.getId());
        return result;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return SignupTicketGrantAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
