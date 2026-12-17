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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The servlet chain in {@code shadow} mode: the access is resolved and logged, today's token still answers. */
@WebMvcTest(controllers = GatewayAuthShadowModeTest.CallerController.class,
        properties = GatewayAuthSecurityConfig.MODE_PROPERTY + "=shadow")
@ContextConfiguration(classes = {GatewayAuthSecurityConfig.class,
        GatewayAuthShadowModeTest.CallerController.class})
class GatewayAuthShadowModeTest {

    private static final String OPEN_PATH = "/open";
    private static final String ADMIN_ONLY_PATH = "/admin-only";
    private static final Date EXPIRED_AT = new Date(1_577_836_800_000L);
    private static final RSAKey KEY = generateKey();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenAccessResolver accessResolver;

    @Test
    void resolvedTechnicianWhoseTokenSaysAdmin_stillPassesTodaysRoleCheck() throws Exception {
        when(accessResolver.resolve(any(Jwt.class))).thenReturn(Access.staff(BuiltInRole.TECHNICIAN));

        mockMvc.perform(post(ADMIN_ONLY_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(content().string("granted"));
        verify(accessResolver).resolve(any(Jwt.class));
    }

    @Test
    void resolvedToken_isTodaysPlainToken() throws Exception {
        when(accessResolver.resolve(any(Jwt.class))).thenReturn(Access.staff(BuiltInRole.ADMIN));

        mockMvc.perform(get(OPEN_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(authenticated().withAuthentication(authentication ->
                        assertThat(authentication).isNotInstanceOf(AccessJwtAuthentication.class)));
    }

    @Test
    void storeDown_stillServesTheRequest() throws Exception {
        when(accessResolver.resolve(any(Jwt.class)))
                .thenThrow(new AccessUnavailableException("Access lookup failed", new IllegalStateException()));

        mockMvc.perform(post(ADMIN_ONLY_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk());
    }

    @Test
    void refusal_stillServesTheRequest() throws Exception {
        when(accessResolver.resolve(any(Jwt.class))).thenThrow(new BadCredentialsException("refused"));

        mockMvc.perform(post(ADMIN_ONLY_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk());
    }

    @Test
    void unexpectedFailure_stillServesTheRequest() throws Exception {
        when(accessResolver.resolve(any(Jwt.class))).thenThrow(new IllegalStateException("bug"));

        mockMvc.perform(post(ADMIN_ONLY_PATH).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk());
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
