package com.openframe.gatewayauth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.TokenAccessResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The servlet chain in {@code enforce} mode with a {@link TokenAccessResolver} bean. */
@WebMvcTest(controllers = GatewayAuthWithAccessResolverTest.CallerController.class,
        properties = GatewayAuthSecurityConfig.MODE_PROPERTY + "=enforce")
@ContextConfiguration(classes = {GatewayAuthSecurityConfig.class,
        GatewayAuthWithAccessResolverTest.CallerController.class})
class GatewayAuthWithAccessResolverTest {

    private static final String OPEN_PATH = "/open";
    private static final String ADMIN_ONLY_PATH = "/admin-only";
    private static final Date EXPIRED_AT = new Date(1_577_836_800_000L);
    private static final RSAKey KEY = generateKey();
    private static final Access TECHNICIAN = Access.staff(BuiltInRole.TECHNICIAN);

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenAccessResolver accessResolver;

    @Test
    void resolvedToken_keepsTheJwtAndScopesAndTakesItsRolesFromTheAccess() throws Exception {
        when(accessResolver.resolve(any(Jwt.class))).thenReturn(TECHNICIAN);

        mockMvc.perform(get(OPEN_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(authenticated()
                        .withAuthenticationName("person@example.com")
                        .withAuthentication(authentication -> {
                            assertThat(authentication).asInstanceOf(type(AccessJwtAuthentication.class))
                                    .returns(TECHNICIAN, AccessJwtAuthentication::getAccess);
                            assertThat(authentication.getPrincipal()).isInstanceOf(Jwt.class);
                            assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                                    .contains("SCOPE_openid", "FACTOR_BEARER")
                                    .containsAll(TECHNICIAN.authorities())
                                    .doesNotContain("ADMIN")
                                    .doesNotHaveDuplicates();
                        }));
    }

    @Test
    void resolvedAdmin_passesTodaysRoleCheck() throws Exception {
        when(accessResolver.resolve(any(Jwt.class))).thenReturn(Access.staff(BuiltInRole.ADMIN));

        mockMvc.perform(post(ADMIN_ONLY_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(content().string("granted"));
    }

    @Test
    void resolvedTechnicianWhoseTokenSaysAdmin_failsTodaysRoleCheck() throws Exception {
        when(accessResolver.resolve(any(Jwt.class))).thenReturn(TECHNICIAN);

        mockMvc.perform(post(ADMIN_ONLY_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isForbidden());
    }

    @Test
    void storeDown_isServiceUnavailableNotUnauthorized() throws Exception {
        when(accessResolver.resolve(any(Jwt.class)))
                .thenThrow(new AccessUnavailableException("Access lookup failed", new IllegalStateException()));

        mockMvc.perform(get(OPEN_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, AccessAwareEntryPoint.RETRY_AFTER_SECONDS))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(unauthenticated());
    }

    @Test
    void refusedToken_isUnauthorized() throws Exception {
        when(accessResolver.resolve(any(Jwt.class))).thenThrow(new BadCredentialsException("refused"));

        mockMvc.perform(get(OPEN_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("Bearer")))
                .andExpect(unauthenticated());
    }

    @Test
    void noToken_isServedAnonymouslyWithoutALookup() throws Exception {
        mockMvc.perform(get(OPEN_PATH))
                .andExpect(status().isOk())
                .andExpect(unauthenticated());
        verifyNoInteractions(accessResolver);
    }

    @Test
    void unreadableToken_isUnauthorizedWithoutALookup() throws Exception {
        mockMvc.perform(get(OPEN_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("error=\"invalid_token\"")));
        verifyNoInteractions(accessResolver);
    }

    private static String admin() {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("https://another-platform.example")
                .expirationTime(EXPIRED_AT)
                .subject("person@example.com")
                .claim("userId", "user-1")
                .claim("tenant_id", "tenant-1")
                .claim("scope", "openid")
                .claim("roles", List.of("ADMIN"))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("key").build(), claims);
        try {
            jwt.sign(new RSASSASigner(KEY));
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot sign the test token", e);
        }
        return "Bearer " + jwt.serialize();
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("key").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot generate the test key", e);
        }
    }

    @RestController
    static class CallerController {

        @GetMapping(OPEN_PATH)
        String open() {
            return "served";
        }

        @PostMapping(ADMIN_ONLY_PATH)
        @PreAuthorize("hasAuthority('ADMIN')")
        String adminOnly() {
            return "granted";
        }
    }
}
