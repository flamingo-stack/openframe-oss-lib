package com.openframe.authz.security.grant;

import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.security.AuthAudit.SignIn;
import com.openframe.authz.service.sso.SignupTicketService;
import com.openframe.authz.service.sso.SignupTicketService.PendingSignup;
import com.openframe.authz.service.user.UserService;
import com.openframe.data.document.auth.AuthUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

import java.util.Optional;

import static com.openframe.authz.support.SsoTestFixtures.activeUser;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SignupTicketGrantAuthenticationProviderTest {

    private static final String TENANT = "tenant-1";

    @Mock
    private SignupTicketService signupTicketService;
    @Mock
    private UserService userService;
    @Mock
    private SignIn signIn;

    @InjectMocks
    private SignupTicketGrantAuthenticationProvider provider;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void authenticate_ticketBoundToAnotherTenant_signInAttemptedByTheTicketEmail() {
        when(signupTicketService.consume("t-1")).thenReturn(Optional.of(ticketBoundTo("other-tenant")));

        assertThatThrownBy(() -> provider.authenticate(redeem(), signIn))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .hasMessage("Signup ticket does not belong to this tenant.");

        verify(signIn).setEmail("ada@acme.com");
    }

    @Test
    void authenticate_lastLoginStampFails_signInResolvedToTheAccount() {
        AuthUser user = activeUser("user-1", TENANT, "ada@acme.com");
        DataAccessResourceFailureException outage = new DataAccessResourceFailureException("Mongo is down");
        when(signupTicketService.consume("t-1")).thenReturn(Optional.of(ticketBoundTo(TENANT)));
        when(userService.findActiveById("user-1")).thenReturn(Optional.of(user));
        doThrow(outage).when(userService).touchLastLogin("ada@acme.com", TENANT);

        assertThatThrownBy(() -> provider.authenticate(redeem(), signIn)).isSameAs(outage);

        verify(signIn).setAccount(user);
    }

    private static PendingSignup ticketBoundTo(String tenantId) {
        return new PendingSignup("ada@acme.com", "Ada", "Lovelace", "google", true, "g-1", "user-1", tenantId, null);
    }

    private static SignupTicketGrantAuthenticationToken redeem() {
        RegisteredClient client = RegisteredClient.withId("rc-1").clientId("bff")
                .authorizationGrantType(SignupTicketGrantAuthenticationToken.GRANT_TYPE)
                .build();
        return new SignupTicketGrantAuthenticationToken(
                new OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.CLIENT_SECRET_BASIC, "secret"),
                "t-1");
    }
}
