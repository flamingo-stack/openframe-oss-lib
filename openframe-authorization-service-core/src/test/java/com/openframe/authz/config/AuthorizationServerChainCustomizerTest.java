package com.openframe.authz.config;

import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.authz.config.tenant.TenantContextFilter;
import com.nimbusds.jose.jwk.JWKSet;
import com.openframe.authz.keys.signing.TenantSigningKeys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * An application adds its filters to the library's authorization-server chain through
 * {@link AuthorizationServerChainCustomizer} beans, applied in their order, instead of declaring a second chain
 * for the same endpoints.
 */
@SpringJUnitWebConfig(AuthorizationServerChainCustomizerTest.Wiring.class)
class AuthorizationServerChainCustomizerTest {

    private static final String MARK = "X-Chain-Customizers";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private TenantSigningKeys tenantSigningKeys;

    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        RSAKey key = new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey((RSAPrivateKey) pair.getPrivate()).keyID("kid-test").build();
        when(tenantSigningKeys.publishedKeys(anyString())).thenReturn(new JWKSet(key.toPublicJWK()));
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new TenantContextFilter())
                .apply(springSecurity()).build();
    }

    @Test
    @DisplayName("Given customizers that add filters, when an OAuth endpoint is called, then their filters run on it in the customizers' order")
    void customizerFilters_runOnOAuthEndpointsInOrder() throws Exception {
        MvcResult result = mvc.perform(get("/acme/oauth2/jwks")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getHeaders(MARK)).containsExactly("first", "second");
    }

    @Configuration
    @Import(AuthorizationServerSessionTest.Wiring.class)
    static class Wiring {

        @Bean
        @Order(2)
        AuthorizationServerChainCustomizer second() {
            return http -> http.addFilterAfter(new MarkFilter("second"), MarkFilter.class);
        }

        @Bean
        @Order(1)
        AuthorizationServerChainCustomizer first() {
            return http -> http.addFilterAfter(new MarkFilter("first"), SecurityContextHolderFilter.class);
        }
    }

    private static final class MarkFilter extends OncePerRequestFilter {

        private final String mark;

        private MarkFilter(String mark) {
            this.mark = mark;
        }

        @Override
        protected String getAlreadyFilteredAttributeName() {
            return super.getAlreadyFilteredAttributeName() + "." + mark;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            response.addHeader(MARK, mark);
            chain.doFilter(request, response);
        }
    }
}
