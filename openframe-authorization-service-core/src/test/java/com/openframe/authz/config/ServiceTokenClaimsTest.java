package com.openframe.authz.config;

import com.openframe.authz.security.grant.PrincipalGrant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.service.user.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** A tenant service's internal-api token from the client_credentials grant (CU-86afmtvhg review, finding 1). */
class ServiceTokenClaimsTest {

    private static final ObjectProvider<PrincipalGrant> NO_PRINCIPAL_GRANTS =
            new StaticListableBeanFactory().getBeanProvider(PrincipalGrant.class);

    private final UserService userService = mock(UserService.class);
    private final AuthorizationServerConfig config = new AuthorizationServerConfig();

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void theTenantsOwnServiceClientGetsAServiceTokenOfThatTenantWithoutAUser() {
        TenantContext.setTenantId("acme");
        JwtEncodingContext context = context("tenant-service-acme");

        config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(context);

        Map<String, Object> claims = context.getClaims().build().getClaims();
        assertThat(claims).containsEntry("tenant_id", "acme").containsEntry("token_use", "internal-service");
        assertThat(claims).doesNotContainKeys("userId", "roles");
        verifyNoInteractions(userService);
    }

    @Test
    void aServiceClientOfAnotherTenantGetsNoTokenSignedWithThisTenantsKey() {
        TenantContext.setTenantId("acme");

        assertThatThrownBy(() -> config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(context("tenant-service-globex")))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    @Test
    void anyOtherClientGetsNoServiceToken() {
        TenantContext.setTenantId("acme");

        assertThatThrownBy(() -> config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(context("openframe-gateway")))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    @Test
    void noServiceTokenWithoutATenantOnTheTokenEndpoint() {
        assertThatThrownBy(() -> config.tokenCustomizer(userService, NO_PRINCIPAL_GRANTS).customize(context("tenant-service-acme")))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    private static JwtEncodingContext context(String clientId) {
        RegisteredClient client = RegisteredClient.withId("rc-" + clientId).clientId(clientId)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS).build();
        return JwtEncodingContext.with(JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder().subject(clientId))
                .registeredClient(client)
                .principal(new OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.CLIENT_SECRET_BASIC, null))
                .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .build();
    }
}
