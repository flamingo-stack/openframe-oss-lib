package com.openframe.security.access;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.gatewayauth.GatewayAuthSecurityConfig;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Date;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Today's gateway auth config alone, as api, ai-agent and external-api load it (none of them scans
 * {@code com.openframe.security}): it brings the access role hierarchy with it, today's tokens and today's {@code @PreAuthorize} expressions give the same answers as before, and
 * the new permissions refuse every token issued today.
 */
@WebMvcTest(controllers = AccessSecurityWithGatewayAuthTest.ExpressionsController.class)
@ContextConfiguration(classes = {GatewayAuthSecurityConfig.class,
        AccessSecurityWithGatewayAuthTest.ExpressionsController.class})
class AccessSecurityWithGatewayAuthTest {

    private static final Date EXPIRED_AT = new Date(1_577_836_800_000L);
    private static final RSAKey UNKNOWN_KEY = generateKey();

    private static final List<String> OWNER = List.of("ADMIN", "OWNER");
    private static final List<String> ADMIN = List.of("ADMIN");
    private static final List<String> AGENT = List.of("AGENT");
    private static final List<String> NO_ROLES = List.of();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    @Test
    void contextHoldsTheAccessRoleHierarchy() {
        assertThat(context.getBeansOfType(RoleHierarchy.class)).hasSize(1);
        assertThat(context.getBean(RoleHierarchy.class).getReachableGrantedAuthorities(
                AuthorityUtils.createAuthorityList(Permissions.TICKETS_MANAGE)))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder(Permissions.TICKETS_MANAGE, Permissions.TICKETS_VIEW);
    }

    @ParameterizedTest(name = "{0} on {1} -> {2}")
    @MethodSource("todaysExpressions")
    void todaysExpressionsGiveTheSameAnswers(List<String> roles, String path, int expectedStatus)
            throws Exception {
        mockMvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, bearer(roles)))
                .andExpect(status().is(expectedStatus));
    }

    @ParameterizedTest
    @MethodSource("todaysTokens")
    void newPermissionsRefuseEveryTokenIssuedToday(List<String> roles) throws Exception {
        mockMvc.perform(post("/devices-view").header(HttpHeaders.AUTHORIZATION, bearer(roles)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/staff-only").header(HttpHeaders.AUTHORIZATION, bearer(roles)))
                .andExpect(status().isForbidden());
    }

    @Test
    void noTokenIssuedTodayPassesTheOwnershipPermission() throws Exception {
        mockMvc.perform(post("/owner-permission").header(HttpHeaders.AUTHORIZATION, bearer(OWNER)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/owner-permission").header(HttpHeaders.AUTHORIZATION, bearer(ADMIN)))
                .andExpect(status().isForbidden());
    }

    @Test
    void accessExemptAdmitsNoTokenIssuedToday() throws Exception {
        mockMvc.perform(post("/exempt").header(HttpHeaders.AUTHORIZATION, bearer(AGENT)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/exempt").header(HttpHeaders.AUTHORIZATION, bearer(OWNER)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/exempt")).andExpect(status().isUnauthorized());
    }

    private static Stream<Arguments> todaysExpressions() {
        Named<List<String>> owner = Named.of("owner", OWNER);
        Named<List<String>> admin = Named.of("admin", ADMIN);
        Named<List<String>> agent = Named.of("agent", AGENT);
        Named<List<String>> none = Named.of("no roles", NO_ROLES);
        return Stream.of(
                arguments(owner, "/admin-or-owner", 200),
                arguments(admin, "/admin-or-owner", 200),
                arguments(agent, "/admin-or-owner", 403),
                arguments(none, "/admin-or-owner", 403),
                arguments(admin, "/admin-or-agent", 200),
                arguments(agent, "/admin-or-agent", 200),
                arguments(none, "/admin-or-agent", 403),
                arguments(admin, "/admin", 200),
                arguments(agent, "/admin", 403),
                arguments(agent, "/agent", 200),
                arguments(admin, "/agent", 403));
    }

    private static Stream<List<String>> todaysTokens() {
        return Stream.of(OWNER, ADMIN, AGENT, NO_ROLES);
    }

    private static String bearer(List<String> roles) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("https://another-platform.example")
                .expirationTime(EXPIRED_AT)
                .subject("user-1")
                .claim("roles", roles)
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("unknown-key").build(), claims);
        try {
            jwt.sign(new RSASSASigner(UNKNOWN_KEY));
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot sign the test token", e);
        }
        return "Bearer " + jwt.serialize();
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("unknown-key").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot generate the test key", e);
        }
    }

    /**
     * One endpoint per expression form used in the services today, and the new annotations.
     */
    @RestController
    static class ExpressionsController {

        @PostMapping("/admin-or-owner")
        @PreAuthorize("hasAnyAuthority('ADMIN','OWNER')")
        String adminOrOwner() {
            return "ok";
        }

        @PostMapping("/admin-or-agent")
        @PreAuthorize("hasAnyAuthority('ADMIN', 'AGENT')")
        String adminOrAgent() {
            return "ok";
        }

        @PostMapping("/admin")
        @PreAuthorize("hasAuthority('ADMIN')")
        String admin() {
            return "ok";
        }

        @PostMapping("/agent")
        @PreAuthorize("hasAuthority('AGENT')")
        String agent() {
            return "ok";
        }

        @PostMapping("/devices-view")
        @RequiresPermission(Permissions.DEVICES_VIEW)
        String devicesView() {
            return "ok";
        }

        @PostMapping("/staff-only")
        @StaffOnly
        String staffOnly() {
            return "ok";
        }

        @PostMapping("/owner-permission")
        @RequiresPermission(Permissions.OWNERSHIP_TRANSFER)
        String ownerPermission() {
            return "ok";
        }

        @PostMapping("/exempt")
        @AccessExempt(reason = "test")
        String exempt() {
            return "ok";
        }
    }
}
