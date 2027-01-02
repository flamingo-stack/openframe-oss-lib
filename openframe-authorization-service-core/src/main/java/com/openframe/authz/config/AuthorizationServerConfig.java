package com.openframe.authz.config;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.keys.signing.TenantJwtEncoder;
import com.openframe.authz.keys.signing.TenantSigningKeys;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.LogoutAuditProvider;
import com.openframe.authz.security.ProviderAwareAuthenticationEntryPoint;
import com.openframe.authz.security.grant.AppleNativeGrantAuthenticationConverter;
import com.openframe.authz.security.grant.AppleNativeGrantAuthenticationProvider;
import com.openframe.authz.security.grant.PrincipalGrant;
import com.openframe.authz.security.grant.PrincipalGrantRevocationGuard;
import com.openframe.authz.security.grant.PrincipalGrants;
import com.openframe.authz.security.grant.SignupTicketGrantAuthenticationConverter;
import com.openframe.authz.security.grant.SignupTicketGrantAuthenticationProvider;
import com.openframe.authz.service.sso.SignupTicketService;
import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.service.sso.SsoOidcUserService;
import com.openframe.authz.service.sso.apple.AppleAuthorizationCodeClient;
import com.openframe.authz.service.sso.apple.AppleTokenService;
import com.openframe.authz.service.sso.apple.AppleNativeTokenVerifier;
import com.openframe.authz.service.auth.strategy.SsoProviderRegistry;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.authz.service.auth.TenantServiceClients;
import com.openframe.authz.service.tenant.TenantService;
import com.openframe.authz.service.user.UserService;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.model.audit.AuditConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.token.DelegatingOAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2AccessTokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2RefreshTokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.openframe.authz.util.AuthUserPrincipals;
import com.openframe.authz.security.ThrottlingAuthenticationManager;
import com.openframe.authz.service.ratelimit.LoginAttemptLimiter;

import static com.openframe.authz.config.tenant.TenantContext.getTenantId;

/**
 * OAuth2 Authorization Server Configuration
 */
@Configuration
@EnableWebSecurity
@Slf4j
public class AuthorizationServerConfig {

    // internal-api tells service tokens from user tokens by this claim (saas-lib InternalAuthClaims)
    static final String TENANT_ID_CLAIM = "tenant_id";
    static final String SERVICE_TOKEN_USE_CLAIM = "token_use";
    static final String SERVICE_TOKEN_USE = "internal-service";

    @Bean
    @Order(1)
    public SecurityFilterChain authorizationServerSecurityFilterChain(
            HttpSecurity http,
            SsoProviderRegistry ssoProviderRegistry,
            AppleNativeTokenVerifier appleNativeTokenVerifier,
            AppleAuthorizationCodeClient appleAuthorizationCodeClient,
            AppleTokenService appleTokenService,
            SignupTicketService signupTicketService,
            SsoIdentityService ssoIdentityService,
            SsoOidcUserService ssoOidcUserService,
            UserService userService,
            OAuth2AuthorizationService authorizationService,
            OAuth2TokenGenerator<? extends OAuth2Token> tokenGenerator,
            AuthAudit authAudit,
            ObjectProvider<AuthorizationServerChainCustomizer> chainCustomizers,
            ObjectProvider<PrincipalGrant> principalGrants) {

        // Constructed inline ON PURPOSE — never expose an AuthenticationProvider as a bean: Spring
        // Boot then makes it the global AuthenticationManager's ONLY provider and skips wiring the
        // UserDetailsService DaoAuthenticationProvider, which silently breaks every password login
        // with an instant ProviderNotFoundException.
        var appleNativeGrantAuthenticationProvider = new AppleNativeGrantAuthenticationProvider(
                appleNativeTokenVerifier, appleAuthorizationCodeClient, appleTokenService,
                ssoIdentityService, ssoOidcUserService, userService, authorizationService, tokenGenerator, authAudit);
        var signupTicketGrantAuthenticationProvider = new SignupTicketGrantAuthenticationProvider(
                signupTicketService, userService, authorizationService, tokenGenerator, authAudit);

        PrincipalGrants ownSessionGrants = principalGrantsOf(principalGrants);

        var as = new OAuth2AuthorizationServerConfigurer();
        AuthorizationServerSettings settings = AuthorizationServerSettings
                .builder()
                .multipleIssuersAllowed(true)
                .build();

        http.with(as, config -> {
            config.oidc(Customizer.withDefaults());
            config.authorizationServerSettings(settings);
            // Native Sign in with Apple: the iOS app's identity token + single-use code are
            // exchanged for OpenFrame tokens at this same token endpoint, so minting, claims,
            // persistence and refresh reuse the standard machinery.
            config.tokenEndpoint(token -> token
                    .accessTokenRequestConverter(new AppleNativeGrantAuthenticationConverter())
                    .authenticationProvider(appleNativeGrantAuthenticationProvider)
                    .accessTokenRequestConverter(new SignupTicketGrantAuthenticationConverter())
                    .authenticationProvider(signupTicketGrantAuthenticationProvider));
            config.tokenRevocationEndpoint(revocation -> revocation.authenticationProviders(providers ->
                    providers.replaceAll(provider ->
                            auditedRevocation(provider, authorizationService, ownSessionGrants, authAudit))));
        });
        var endpoints = as.getEndpointsMatcher();
        var signInRedirect = new ProviderAwareAuthenticationEntryPoint(ssoProviderRegistry);
        var browserPage = browserPageRequest();

        http
                .securityMatcher(endpoints)
                .authorizeHttpRequests(a -> a.anyRequest().authenticated())
                .csrf(csrf -> csrf.ignoringRequestMatchers(endpoints))
                .cors(AbstractHttpConfigurer::disable)
                .exceptionHandling(ex -> ex.defaultAuthenticationEntryPointFor(signInRedirect, browserPage))
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(userInfoBearerTokenResolver(settings))
                        .jwt(Customizer.withDefaults()));
        for (AuthorizationServerChainCustomizer customizer : chainCustomizers.orderedStream().toList()) {
            customizer.customize(http);
        }
        return http.build();
    }

    private static PrincipalGrants principalGrantsOf(ObjectProvider<PrincipalGrant> principalGrants) {
        List<PrincipalGrant> grants = principalGrants.orderedStream().toList();
        return new PrincipalGrants(grants);
    }

    private static AuthenticationProvider auditedRevocation(AuthenticationProvider revocation,
                                                            OAuth2AuthorizationService authorizationService,
                                                            PrincipalGrants ownSessionGrants,
                                                            AuthAudit authAudit) {
        AuthenticationProvider guarded = guardedRevocation(revocation, authorizationService, ownSessionGrants);
        return new LogoutAuditProvider(guarded, authAudit);
    }

    private static AuthenticationProvider guardedRevocation(AuthenticationProvider revocation,
                                                            OAuth2AuthorizationService authorizationService,
                                                            PrincipalGrants ownSessionGrants) {
        if (ownSessionGrants.isEmpty()) {
            return revocation;
        }
        return new PrincipalGrantRevocationGuard(revocation, authorizationService, ownSessionGrants);
    }

    /**
     * An access token is read as a Bearer on the userinfo endpoint only. On the authorize endpoint it would pass for a
     * sign-in and get a code, and with it a refresh token. Without this, only Spring's filter order refuses it: the
     * caller of an authorize request is read before the Bearer filter runs, but the caller of a pushed one
     * (request_uri) after it.
     */
    private static BearerTokenResolver userInfoBearerTokenResolver(AuthorizationServerSettings settings) {
        RequestMatcher userInfo = PathPatternRequestMatcher.pathPattern("/**" + settings.getOidcUserInfoEndpoint());
        BearerTokenResolver bearerToken = new DefaultBearerTokenResolver();
        return request -> userInfo.matches(request) ? bearerToken.resolve(request) : null;
    }

    /**
     * A browser opening a page: it asks for HTML by name. A request without an Accept header, or with {@code *&#47;*},
     * is a script or an API client; sent to the sign-in redirect it would create a session for whatever tenant it
     * names, so it gets the plain 401 instead.
     */
    private static MediaTypeRequestMatcher browserPageRequest() {
        MediaTypeRequestMatcher matcher = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
        Set<MediaType> ignoredMediaTypes = Set.of(MediaType.ALL);
        matcher.setIgnoredMediaTypes(ignoredMediaTypes);
        return matcher;
    }

    /** Public keys only: signing goes through {@link TenantJwtEncoder}. */
    @Bean
    public JWKSource<SecurityContext> jwkSource(TenantSigningKeys tenantSigningKeys) {
        return (jwkSelector, securityContext) -> {
            String tenantId = getTenantId();
            if (tenantId == null || tenantId.isBlank()) {
                log.error("JWKS request without resolved tenant id");
                throw new IllegalStateException("Tenant id not resolved for JWK request");
            }
            return jwkSelector.select(tenantSigningKeys.publishedKeys(tenantId));
        };
    }

    /**
     * Mirrors Spring Authorization Server's default generator composition (JWT access tokens via
     * the tenant-keyed encoder + customizer, opaque refresh tokens) as an explicit bean so custom
     * grants — the native Apple exchange — mint through the exact same path as the built-in ones.
     */
    @Bean
    public OAuth2TokenGenerator<? extends OAuth2Token> tokenGenerator(JwtEncoder jwtEncoder,
                                                                      OAuth2TokenCustomizer<JwtEncodingContext> tokenCustomizer) {
        JwtGenerator jwtGenerator = new JwtGenerator(jwtEncoder);
        jwtGenerator.setJwtCustomizer(tokenCustomizer);
        return new DelegatingOAuth2TokenGenerator(
                jwtGenerator, new OAuth2AccessTokenGenerator(), new OAuth2RefreshTokenGenerator());
    }

    @Bean
    public JwtDecoder jwtDecoder(JWKSource<SecurityContext> jwkSource) {
        return OAuth2AuthorizationServerConfiguration.jwtDecoder(jwkSource);
    }

    @Bean
    public JwtEncoder jwtEncoder(TenantSigningKeys tenantSigningKeys) {
        return new TenantJwtEncoder(tenantSigningKeys, TenantContext::getTenantId);
    }

    /**
     * JWT token customizer to add custom claims
     */
    @Bean
    public OAuth2TokenCustomizer<JwtEncodingContext> tokenCustomizer(UserService userService,
                                                                    ObjectProvider<PrincipalGrant> principalGrants) {
        PrincipalGrants ownClaimsGrants = principalGrantsOf(principalGrants);
        return context -> {
            String tenantId = getTenantId();
            if (AuthorizationGrantType.CLIENT_CREDENTIALS.equals(context.getAuthorizationGrantType())) {
                serviceTokenClaims(context, tenantId);
                return;
            }
            if (ownClaimsGrants.customizeIfOwned(context, tenantId)) {
                return;
            }
            Authentication authentication = context.getPrincipal();

            String username = authentication != null ? authentication.getName().toLowerCase(Locale.ROOT) : null;

            AuthUser user = userService
                    .findActiveByEmailAndTenant(username, tenantId)
                    .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));

            if ("access_token".equals(context.getTokenType().getValue())) {
                try {
                    if (context.getAuthorizationGrantType() != null
                            && "refresh_token".equals(context.getAuthorizationGrantType().getValue())) {
                        userService.touchLastLogin(user.getEmail(), tenantId);
                    }
                } catch (Exception e) {
                    log.warn("Failed to update lastLogin on refresh token: {}", e.getMessage());
                }

                context.getClaims().claims(claims -> {
                    claims.put(TENANT_ID_CLAIM, tenantId);
                    claims.put("userId", user.getId());

                    claims.put("roles", UserRole.effective(user.getRoles()).stream()
                            .map(UserRole::name).toList());
                    OAuth2Authorization authorization = context.getAuthorization();
                    if (authorization != null) {
                        claims.put(AuditConstants.SESSION_CLAIM, AuthAudit.sessionOf(authorization));
                    }
                });
            }
        };
    }


    /**
     * A tenant service's internal-api token: no user behind it. Only the tenant's own service client gets one, on its
     * own tenant's token endpoint, so a client of one tenant can never get a token signed with another tenant's key.
     */
    private static boolean isOwnServiceClient(String tenantId, String clientId) {
        return tenantId != null && TenantServiceClients.clientId(tenantId).equals(clientId);
    }

    private static void serviceTokenClaims(JwtEncodingContext context, String tenantId) {
        String clientId = context.getRegisteredClient().getClientId();
        if (!isOwnServiceClient(tenantId, clientId)) {
            log.warn("Refusing a service token to clientId='{}' on the token endpoint of tenantId='{}'", clientId, tenantId);
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.UNAUTHORIZED_CLIENT);
        }
        context.getClaims().claims(claims -> {
            claims.put(TENANT_ID_CLAIM, tenantId);
            claims.put(SERVICE_TOKEN_USE_CLAIM, SERVICE_TOKEN_USE);
        });
    }

    /**
     * UserDetailsService for Spring Security authentication
     */
    @Bean
    public UserDetailsService userDetailsService(UserService userService, TenantService tenantService,
                                                 SSOConfigService ssoConfigService) {
        return username -> {
            String tenantId = getTenantId();
            // Both before the user lookup, so the refusal is the same for every email and reveals no account.
            tenantService.refuseLoginUnlessActive(tenantId);
            ssoConfigService.refuseUnlessOpenframeLoginEnabled(tenantId);
            AuthUser user = userService.findActiveByEmailAndTenant(username.toLowerCase(Locale.ROOT), tenantId)
                    .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));

            // SSO-provisioned users may have no usable password hash; {noop} here would make the
            // EMPTY password valid for them. Absent hash = password login unavailable, full stop.
            if (user.getPasswordHash() == null || user.getPasswordHash().isBlank()) {
                throw new UsernameNotFoundException("Password login not available for: " + username);
            }

            return AuthUserPrincipals.userDetails(user);
        };
    }

    /**
     * Password encoder for secure password hashing
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * AuthenticationManager for form login and programmatic authentication, behind the failed-login limits.
     * Uses our UserDetailsService and PasswordEncoder.
     */
    @Bean
    public AuthenticationManager authenticationManager(UserDetailsService userDetailsService,
                                                       PasswordEncoder passwordEncoder,
                                                       LoginAttemptLimiter loginAttemptLimiter) {
        return new ThrottlingAuthenticationManager(passwordAuthenticationManager(userDetailsService, passwordEncoder),
                loginAttemptLimiter, passwordEncoder);
    }

    /** Not a bean: the plain manager without the failure limits, which the bean above wraps. */
    AuthenticationManager passwordAuthenticationManager(UserDetailsService userDetailsService,
                                                        PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }
}
