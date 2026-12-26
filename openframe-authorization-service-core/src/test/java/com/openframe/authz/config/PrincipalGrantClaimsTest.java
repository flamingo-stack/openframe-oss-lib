package com.openframe.authz.config;

import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.security.grant.PrincipalGrant;
import com.openframe.authz.service.user.UserService;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.user.UserRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrincipalGrantClaimsTest {

    private static final String TENANT_ID = "acme";
    private static final String ACCOUNT_ID = "account-1";
    private static final String STAFF_EMAIL = "anna@acme.com";
    private static final String STAFF_USER_ID = "user-1";
    private static final AuthorizationGrantType PERSON_GRANT = new AuthorizationGrantType("urn:test:person");
    private static final AuthorizationGrantType PERSON_RENEWAL = new AuthorizationGrantType("urn:test:person-refresh");

    @Mock private UserService userService;
    @Mock private PrincipalGrant personGrant;

    private final AuthorizationServerConfig config = new AuthorizationServerConfig();
    private RegisteredClient gatewayClient;
    private ObjectProvider<PrincipalGrant> principalGrants;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT_ID);
        gatewayClient = RegisteredClient.withId("rc-gateway").clientId("openframe-gateway")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .authorizationGrantType(PERSON_GRANT)
                .authorizationGrantType(PERSON_RENEWAL)
                .redirectUri("https://shared.example/oauth/callback")
                .build();
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("personGrant", personGrant);
        principalGrants = beans.getBeanProvider(PrincipalGrant.class);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void tokenCustomizer_grantOwnedByAPrincipalGrant_ownerWritesTheClaimsWithoutAStaffLookup() {
        // setup
        when(personGrant.owns(PERSON_GRANT)).thenReturn(true);
        JwtEncodingContext context = context(PERSON_GRANT, PERSON_GRANT, ACCOUNT_ID);

        // execution
        config.tokenCustomizer(userService, principalGrants).customize(context);

        // verifications
        verify(personGrant).customize(context, TENANT_ID);
        verifyNoInteractions(userService);
    }

    @Test
    void tokenCustomizer_renewalGrantOwnedByAPrincipalGrant_ownerWritesTheClaimsWithoutAStaffLookup() {
        // setup
        when(personGrant.owns(PERSON_RENEWAL)).thenReturn(true);
        JwtEncodingContext context = context(PERSON_RENEWAL, PERSON_GRANT, ACCOUNT_ID);

        // execution
        config.tokenCustomizer(userService, principalGrants).customize(context);

        // verifications
        verify(personGrant).customize(context, TENANT_ID);
        verifyNoInteractions(userService);
    }

    @Test
    void tokenCustomizer_builtInRefreshOfASessionBegunWithAPrincipalGrant_refusedAsInvalidGrant() {
        // setup
        when(personGrant.owns(AuthorizationGrantType.REFRESH_TOKEN)).thenReturn(false);
        when(personGrant.owns(PERSON_GRANT)).thenReturn(true);
        JwtEncodingContext context = context(AuthorizationGrantType.REFRESH_TOKEN, PERSON_GRANT, ACCOUNT_ID);

        // execution
        OAuth2AuthenticationException refusal = assertThrows(OAuth2AuthenticationException.class,
                () -> config.tokenCustomizer(userService, principalGrants).customize(context));

        // verifications
        assertThat(refusal.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.INVALID_GRANT);
        assertThat(refusal.getMessage()).contains("began with another grant");
        verify(personGrant, never()).customize(context, TENANT_ID);
        verifyNoInteractions(userService);
    }

    @Test
    void tokenCustomizer_staffRefreshOfAStaffSession_staffClaimsAsToday() {
        // setup
        when(personGrant.owns(AuthorizationGrantType.REFRESH_TOKEN)).thenReturn(false);
        when(personGrant.owns(AuthorizationGrantType.AUTHORIZATION_CODE)).thenReturn(false);
        AuthUser staff = new AuthUser();
        staff.setId(STAFF_USER_ID);
        staff.setEmail(STAFF_EMAIL);
        staff.setRoles(List.of(UserRole.ADMIN));
        when(userService.findActiveByEmailAndTenant(STAFF_EMAIL, TENANT_ID)).thenReturn(Optional.of(staff));
        JwtEncodingContext context = context(AuthorizationGrantType.REFRESH_TOKEN,
                AuthorizationGrantType.AUTHORIZATION_CODE, STAFF_EMAIL);

        // execution
        config.tokenCustomizer(userService, principalGrants).customize(context);

        // verifications
        Map<String, Object> claims = context.getClaims().build().getClaims();
        assertThat(claims)
                .containsEntry("tenant_id", TENANT_ID)
                .containsEntry("userId", STAFF_USER_ID)
                .containsKey("roles");
        verify(personGrant, never()).customize(context, TENANT_ID);
    }

    private JwtEncodingContext context(AuthorizationGrantType asked, AuthorizationGrantType begunWith,
                                       String principalName) {
        Authentication principal = new UsernamePasswordAuthenticationToken(principalName, null, List.of());
        OAuth2Authorization authorization = OAuth2Authorization.withRegisteredClient(gatewayClient)
                .id("session-1")
                .principalName(principalName)
                .authorizationGrantType(begunWith)
                .build();
        JwsHeader.Builder headers = JwsHeader.with(SignatureAlgorithm.RS256);
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().subject(principalName);
        return JwtEncodingContext.with(headers, claims)
                .registeredClient(gatewayClient)
                .principal(principal)
                .authorization(authorization)
                .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .authorizationGrantType(asked)
                .build();
    }
}
