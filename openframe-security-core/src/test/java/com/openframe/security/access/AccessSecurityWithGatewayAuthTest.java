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
 * {@code com.openframe.security}): it brings the access role hierarchy with it, today's {@code @PreAuthorize}
 * expressions give the same answers as before, and the catalogue annotations answer today's tokens as today: Admin
 * and Owner pass, only the Owner transfers ownership, a device passes only the device annotations.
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

    @ParameterizedTest(name = "{0} on {1} -> {2}")
    @MethodSource("catalogueAnnotations")
    void catalogueAnnotationsAnswerTodaysTokensAsToday(List<String> roles, String path, int expectedStatus)
            throws Exception {
        mockMvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, bearer(roles)))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void aRequestWithoutATokenIsUnauthorized() throws Exception {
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

    /**
     * The bridge in the role hierarchy: Admin and Owner pass every catalogue permission and the staff annotations,
     * only the Owner transfers ownership, a device passes the device annotations, a token without roles nothing.
     */
    private static Stream<Arguments> catalogueAnnotations() {
        Named<List<String>> owner = Named.of("owner", OWNER);
        Named<List<String>> admin = Named.of("admin", ADMIN);
        Named<List<String>> agent = Named.of("agent", AGENT);
        Named<List<String>> none = Named.of("no roles", NO_ROLES);
        return Stream.of(
                arguments(owner, "/devices-view", 200),
                arguments(admin, "/devices-view", 200),
                arguments(agent, "/devices-view", 403),
                arguments(none, "/devices-view", 403),
                arguments(owner, "/staff-only", 200),
                arguments(admin, "/staff-only", 200),
                arguments(agent, "/staff-only", 403),
                arguments(none, "/staff-only", 403),
                arguments(owner, "/owner-permission", 200),
                arguments(admin, "/owner-permission", 403),
                arguments(agent, "/owner-permission", 403),
                arguments(owner, "/exempt", 200),
                arguments(admin, "/exempt", 200),
                arguments(agent, "/exempt", 403),
                arguments(none, "/exempt", 403),
                arguments(agent, "/device-only", 200),
                arguments(admin, "/device-only", 403),
                arguments(agent, "/staff-or-device", 200),
                arguments(admin, "/staff-or-device", 200),
                arguments(none, "/staff-or-device", 403));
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

        @PostMapping("/device-only")
        @DeviceOnly
        String deviceOnly() {
            return "ok";
        }

        @PostMapping("/staff-or-device")
        @StaffOrDevice
        String staffOrDevice() {
            return "ok";
        }
    }
}
