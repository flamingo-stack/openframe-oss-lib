package com.openframe.authz.config;

import com.openframe.authz.security.grant.PrincipalGrant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.authz.service.tenant.TenantService;
import com.openframe.authz.service.user.UserService;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.model.audit.AuditConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

import java.util.List;
import java.util.Optional;

import static com.openframe.authz.support.SsoTestFixtures.activeUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static com.openframe.core.exception.AuthErrorCode.ACCOUNT_BLOCKED;
import static com.openframe.core.exception.AuthErrorCode.PASSWORD_LOGIN_DISABLED;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthorizationServerBeansTest {

    private static final ObjectProvider<PrincipalGrant> NO_PRINCIPAL_GRANTS =
            new StaticListableBeanFactory().getBeanProvider(PrincipalGrant.class);

    private static final String TENANT = "tenant-1";

    private final AuthorizationServerConfig config = new AuthorizationServerConfig();
    private final UserService userService = mock(UserService.class);
    private final TenantService tenantService = mock(TenantService.class);
    private final SSOConfigService ssoConfigService = mock(SSOConfigService.class);
    private AuthUser owner;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
        owner = activeUser("user-1", TENANT, "owner@acme.com");
        owner.setRoles(List.of(UserRole.OWNER));
        owner.setPasswordHash(new BCryptPasswordEncoder(4).encode("Str0ng-password!"));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private JwtEncodingContext.Builder context(OAuth2TokenType type, AuthorizationGrantType grant, String principal) {
        return JwtEncodingContext.with(JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder().subject(principal))
                .principal(new UsernamePasswordAuthenticationToken(principal, null))
                .tokenType(type)
                .authorizationGrantType(grant);
    }

    private OAuth2Authorization.Builder signInAuthorization() {
        RegisteredClient client = RegisteredClient.withId("rc-1").clientId("bff").redirectUri("https://app/cb")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).build();
        return OAuth2Authorization.withRegisteredClient(client).id("sign-in-1")
                .principalName("owner@acme.com")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE);
    }

    @Test
    void shouldAddTenantUserAndEffectiveRolesToAccessToken() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        OAuth2TokenCustomizer<JwtEncodingContext> customizer = config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS);
        JwtEncodingContext ctx = context(OAuth2TokenType.ACCESS_TOKEN, AuthorizationGrantType.AUTHORIZATION_CODE, "Owner@Acme.com").build();

        customizer.customize(ctx);

        JwtClaimsSet claims = ctx.getClaims().build();
        assertThat(claims.<String>getClaim("tenant_id")).isEqualTo(TENANT);
        assertThat(claims.<String>getClaim("userId")).isEqualTo("user-1");
        assertThat(claims.<List<String>>getClaim("roles")).containsExactlyInAnyOrder("OWNER", "ADMIN");
        verify(userService, never()).touchLastLogin("owner@acme.com", TENANT);
    }

    @Test
    void tokenCustomizer_authorizationWithoutLoginSession_putsAuthorizationIdAsSid() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        JwtEncodingContext ctx = context(OAuth2TokenType.ACCESS_TOKEN, AuthorizationGrantType.REFRESH_TOKEN,
                "owner@acme.com").authorization(signInAuthorization().build()).build();

        config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(ctx);

        assertThat(ctx.getClaims().build().getClaims()).containsEntry("sid", "sign-in-1");
    }

    @Test
    void tokenCustomizer_noAuthorization_leavesSidOut() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        JwtEncodingContext ctx = context(OAuth2TokenType.ACCESS_TOKEN, AuthorizationGrantType.AUTHORIZATION_CODE,
                "owner@acme.com").build();

        config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(ctx);

        assertThat(ctx.getClaims().build().getClaims()).doesNotContainKey("sid");
    }

    @Test
    void tokenCustomizer_authorizationWithLoginSession_putsSessionHashAsSid() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        OAuth2Authorization signIn = signInAuthorization()
                .attribute(AuditConstants.SESSION_ATTRIBUTE, "session-hash")
                .build();
        JwtEncodingContext ctx = context(OAuth2TokenType.ACCESS_TOKEN, AuthorizationGrantType.AUTHORIZATION_CODE,
                "owner@acme.com").authorization(signIn).build();

        config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(ctx);

        assertThat(ctx.getClaims().build().getClaims()).containsEntry("sid", "session-hash");
    }

    @Test
    void shouldTouchLastLoginOnRefreshGrant() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));

        config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(
                context(OAuth2TokenType.ACCESS_TOKEN, AuthorizationGrantType.REFRESH_TOKEN, "owner@acme.com").build());

        verify(userService).touchLastLogin("owner@acme.com", TENANT);
    }

    @Test
    void tokenCustomizer_lastLoginUpdateFailsOnRefresh_stillAddsClaims() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        doThrow(new DataAccessResourceFailureException("Mongo unreachable"))
                .when(userService).touchLastLogin("owner@acme.com", TENANT);
        JwtEncodingContext ctx = context(OAuth2TokenType.ACCESS_TOKEN, AuthorizationGrantType.REFRESH_TOKEN,
                "owner@acme.com").build();

        config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(ctx);

        assertThat(ctx.getClaims().build().getClaims()).containsEntry("userId", "user-1");
    }

    @Test
    void shouldRefuseToMintForPrincipalWithoutActiveUserInRequestTenant() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(
                context(OAuth2TokenType.ACCESS_TOKEN, AuthorizationGrantType.AUTHORIZATION_CODE, "owner@acme.com").build()))
                .isInstanceOf(UsernameNotFoundException.class);
    }

    @Test
    void shouldNotAddClaimsToIdToken() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        JwtEncodingContext ctx = context(new OAuth2TokenType("id_token"), AuthorizationGrantType.AUTHORIZATION_CODE,
                "owner@acme.com").build();

        config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(ctx);

        assertThat(ctx.getClaims().build().getClaims()).doesNotContainKeys("tenant_id", "roles");
    }

    @Test
    void shouldLoadPasswordUserScopedToRequestTenant() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        UserDetailsService details = config.userDetailsService(userService, tenantService, ssoConfigService);

        UserDetails loaded = details.loadUserByUsername("OWNER@acme.com");

        assertThat(loaded.getUsername()).isEqualTo("owner@acme.com");
        assertThat(loaded.getAuthorities()).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_OWNER");
    }

    @Test
    void shouldRefusePasswordLoginWithoutUserInTenantOrWithoutHash() {
        UserDetailsService details = config.userDetailsService(userService, tenantService, ssoConfigService);
        AuthUser ssoOnly = activeUser("u2", TENANT, "sso@acme.com");
        ssoOnly.setPasswordHash(" ");
        when(userService.findActiveByEmailAndTenant("ghost@acme.com", TENANT)).thenReturn(Optional.empty());
        when(userService.findActiveByEmailAndTenant("sso@acme.com", TENANT)).thenReturn(Optional.of(ssoOnly));

        assertThatThrownBy(() -> details.loadUserByUsername("ghost@acme.com")).isInstanceOf(UsernameNotFoundException.class);
        assertThatThrownBy(() -> details.loadUserByUsername("sso@acme.com"))
                .isInstanceOf(UsernameNotFoundException.class)
                .hasMessageContaining("Password login not available");
    }

    @Test
    void shouldAuthenticatePasswordsWithBcryptOnly() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        var manager = config.passwordAuthenticationManager(config.userDetailsService(userService, tenantService, ssoConfigService), config.passwordEncoder());

        assertThat(config.passwordEncoder()).isInstanceOf(BCryptPasswordEncoder.class);
        assertThat(manager.authenticate(new UsernamePasswordAuthenticationToken("owner@acme.com", "Str0ng-password!"))
                .isAuthenticated()).isTrue();
        assertThatThrownBy(() -> manager.authenticate(new UsernamePasswordAuthenticationToken("owner@acme.com", "wrong")))
                .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
    }

    @Test
    void shouldGiveSameErrorForUnknownUserAndWrongPassword() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        when(userService.findActiveByEmailAndTenant("ghost@acme.com", TENANT)).thenReturn(Optional.empty());
        var manager = config.passwordAuthenticationManager(config.userDetailsService(userService, tenantService, ssoConfigService), config.passwordEncoder());

        assertThatThrownBy(() -> manager.authenticate(new UsernamePasswordAuthenticationToken("ghost@acme.com", "x")))
                .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
    }

    @Test
    void shouldRefusePasswordLoginIntoBlockedTenantBeforeLookingUpTheUser() {
        doThrow(new AuthFlowException(ACCOUNT_BLOCKED, ACCOUNT_BLOCKED.getMessage())).when(tenantService).refuseLoginUnlessActive(TENANT);
        UserDetailsService details = config.userDetailsService(userService, tenantService, ssoConfigService);

        assertThatThrownBy(() -> details.loadUserByUsername("owner@acme.com"))
                .isInstanceOf(AuthFlowException.class)
                .hasMessage(ACCOUNT_BLOCKED.getMessage())
                .extracting(e -> ((AuthFlowException) e).getCode())
                .isEqualTo(ACCOUNT_BLOCKED);
        verify(userService, never()).findActiveByEmailAndTenant(anyString(), anyString());
    }

    @Test
    void shouldFailPasswordAuthenticationForBlockedTenantEvenWithTheRightPassword() {
        doThrow(new AuthFlowException(ACCOUNT_BLOCKED, ACCOUNT_BLOCKED.getMessage())).when(tenantService).refuseLoginUnlessActive(TENANT);
        var manager = config.passwordAuthenticationManager(config.userDetailsService(userService, tenantService, ssoConfigService), config.passwordEncoder());

        assertThatThrownBy(() -> manager.authenticate(new UsernamePasswordAuthenticationToken("owner@acme.com", "Str0ng-password!")))
                .isInstanceOf(InternalAuthenticationServiceException.class)
                .hasCauseInstanceOf(AuthFlowException.class);
    }

    @Test
    void shouldAuthenticatePasswordLoginIntoActiveTenant() {
        when(userService.findActiveByEmailAndTenant("owner@acme.com", TENANT)).thenReturn(Optional.of(owner));
        var manager = config.passwordAuthenticationManager(config.userDetailsService(userService, tenantService, ssoConfigService), config.passwordEncoder());

        assertThat(manager.authenticate(new UsernamePasswordAuthenticationToken("owner@acme.com", "Str0ng-password!"))
                .isAuthenticated()).isTrue();
        verify(tenantService).refuseLoginUnlessActive(TENANT);
    }

    @Test
    void shouldRefusePasswordLoginWhenOpenframeLoginIsOffBeforeLookingUpTheUser() {
        doThrow(new AuthFlowException(PASSWORD_LOGIN_DISABLED, PASSWORD_LOGIN_DISABLED.getMessage()))
                .when(ssoConfigService).refuseUnlessOpenframeLoginEnabled(TENANT);
        UserDetailsService details = config.userDetailsService(userService, tenantService, ssoConfigService);

        assertThatThrownBy(() -> details.loadUserByUsername("owner@acme.com"))
                .isInstanceOf(AuthFlowException.class)
                .extracting(e -> ((AuthFlowException) e).getCode())
                .isEqualTo(PASSWORD_LOGIN_DISABLED);
        verify(userService, never()).findActiveByEmailAndTenant(anyString(), anyString());
    }
}
