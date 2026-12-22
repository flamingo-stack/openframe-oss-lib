package com.openframe.gateway.security.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import com.openframe.security.access.PrincipalType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.test.StepVerifier;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import reactor.core.publisher.Mono;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The MeshCentral session gate on its own. With built-in roles an Admin always holds Remote sessions Manage, so
 * these callers are hand-made: {@code ROLE_ADMIN} with and without the session permission.
 */
@ExtendWith(OutputCaptureExtension.class)
class MeshCentralSessionAccessTest {

    private static final String DESKTOP = "/ws/tools/meshcentral-server/meshrelay.ashx?p=2";
    private static final String TERMINAL = "/ws/tools/meshcentral-server/meshrelay.ashx?p=1";
    private static final String FILES = "/ws/tools/meshcentral-server/meshrelay.ashx?p=5";

    @ParameterizedTest
    @CsvSource({DESKTOP, TERMINAL, FILES, "/ws/tools/meshcentral-server/MeshRelay.ashx/",
            "/ws/tools/MESHCENTRAL-SERVER/meshrelay.ashx", "/ws/tools/meshcentral-server/sshrelay.ashx",
            "/ws/tools/meshcentral-server/sshterminalrelay.ashx", "/ws/tools/meshcentral-server/sshfilesrelay.ashx",
            "/ws/tools/meshcentral-server/mstscrelay.ashx", "/ws/tools/meshcentral-server/devicefile.ashx",
            "/ws/tools/meshcentral-server/ipkvm.ashx", "/ws/tools/meshcentral-server/ipkvm.ashx/control.ashx",
            "/ws/tools/meshcentral-server/webrelay.ashx", "/ws/tools/meshcentral-server/localrelay.ashx",
            "/ws/tools/meshcentral-server/something-new.ashx", "/ws/tools/meshcentral-server/meshrelay.ashx.js",
            "/ws/tools/meshcentral-server/tenant-1/control.ashx"})
    void enforce_everyMeshCentralSocketButControl_needsTheSessionPermission(String path) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, path, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(granted(gate, path, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_VIEW)).isFalse();
        assertThat(granted(gate, path, "ROLE_ADMIN")).isFalse();
        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
    }

    /**
     * Encoded and dot-segment spellings the tool proxy decodes to the relay: the proxy reads {@code URI.getPath()},
     * so the gate must too, or these would pass on {@code ROLE_ADMIN} alone.
     */
    @ParameterizedTest
    @CsvSource({"/ws/tools/meshcentral-server/meshrelay%2Eashx", "/ws/tools/meshcentral-server/meshrelay%2eashx?p=2",
            "/ws/tools/%6Deshcentral-server/meshrelay.ashx", "/ws/tools/meshcentral-server/x/../meshrelay.ashx",
            "/ws/tools/meshcentral-server/./meshrelay.ashx", "/ws/tools/meshcentral-server/meshrelay.ashx%2F",
            "/ws/tools/meshcentral-server%2Fmeshrelay.ashx"})
    void enforce_encodedSpellingsOfARelay_needTheSessionPermission(String rawPath) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE);

        assertThat(grantedRaw(gate, rawPath, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(grantedRaw(gate, rawPath, "ROLE_ADMIN")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"/ws/tools/meshcentral-server/control.ashx", "/ws/tools/meshcentral-server/Control.ashx/",
            "/ws/tools/fleetmdm-server/x", "/ws/tools/other/meshrelay.ashx",
            "/ws/tools/agent/meshcentral-server/agent.ashx"})
    void enforce_otherToolSockets_keepTodaysRule(String path) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, path, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"OFF", "SHADOW"})
    void offAndShadow_areTodaysRuleAlone(AccessMode mode) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(mode);

        for (String path : new String[] {DESKTOP, TERMINAL, FILES}) {
            assertThat(granted(gate, path, "ROLE_ADMIN")).isTrue();
            assertThat(granted(gate, path, "ROLE_AGENT")).isFalse();
            assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
        }
    }

    /**
     * In shadow today's token carries {@code ROLE_ADMIN} and no catalogue permission, so the gate resolves the
     * access as enforce would: an Admin, who holds Remote sessions Manage, is no "would refuse".
     */
    @ParameterizedTest
    @EnumSource(value = BuiltInRole.class, names = {"ADMIN", "OWNER"})
    void shadow_anAdminOrTheOwner_logsNothing(BuiltInRole role, CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, resolvesTo(Access.staff(role)));

        assertThat(grantedAsToken(gate, DESKTOP)).isTrue();

        assertThat(output).doesNotContain("would refuse MeshCentral session").doesNotContain("could not check");
    }

    /** A role without Remote sessions Manage whose token still says ADMIN: today admits it, enforce would not. */
    @Test
    void shadow_aRoleWithoutRemoteSessionsManage_logsWouldRefuse(CapturedOutput output) {
        Access withoutSessions = new Access.WithRole(PrincipalType.STAFF, "6650c0ffee0000000000c003",
                AccessLevels.of(Map.of(Area.DEVICES, Level.MANAGE, Area.REMOTE_SESSIONS, Level.VIEW)),
                CustomerScope.allCustomers());
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, resolvesTo(withoutSessions));

        assertThat(grantedAsToken(gate, DESKTOP)).isTrue();

        assertThat(output).containsOnlyOnce("would refuse MeshCentral session");
    }

    /** A Technician holds Remote sessions Manage, but enforce gives no ROLE_ADMIN below Admin. */
    @Test
    void shadow_aTechnicianWhoseTokenStillSaysAdmin_logsWouldRefuse(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW,
                resolvesTo(Access.staff(BuiltInRole.TECHNICIAN)));

        assertThat(grantedAsToken(gate, DESKTOP)).isTrue();

        assertThat(output).containsOnlyOnce("would refuse MeshCentral session");
    }

    @Test
    void shadow_aCallerTodaysRuleRefuses_isNotChecked(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, failingResolver());

        assertThat(granted(gate, DESKTOP, "ROLE_AGENT")).isFalse();

        assertThat(output).doesNotContain("would refuse").doesNotContain("could not check");
    }

    @Test
    void shadow_aLookupThatFails_isLoggedAndKeepsTodaysAnswer(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, failingResolver());

        assertThat(grantedAsToken(gate, DESKTOP)).isTrue();

        assertThat(output).containsOnlyOnce("could not check REMOTE_SESSIONS_MANAGE");
    }

    @Test
    void shadow_aLookupThatHangs_answersAfterTheShadowTimeout() {
        ReactiveTokenAccess hangs = new ReactiveTokenAccess(null, null) {
            @Override
            public Mono<Access> resolve(Jwt jwt) {
                return Mono.never();
            }
        };
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, hangs);

        StepVerifier.withVirtualTime(() -> gate.authorize(Mono.just(adminToken()), context(DESKTOP)))
                .expectSubscription()
                .thenAwait(AccessAwareJwtConverter.SHADOW_TIMEOUT)
                .assertNext(decision -> assertThat(decision.isGranted()).isTrue())
                .expectComplete()
                .verify(Duration.ofSeconds(5));
    }

    /** A tenant in shadow under a global off: only that tenant's relays are compared. */
    @Test
    void perTenantShadow_comparesOnlyThatTenantsRequests(CapturedOutput output) {
        AccessModes modes = AccessModes.of(new org.springframework.mock.env.MockEnvironment()
                .withProperty("openframe.gateway.tenant-routing.enabled", "true")
                .withProperty("openframe.access.tenant-modes.tenant-7-1", "shadow"));
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(modes, resolvesTo(Access.staff(BuiltInRole.TECHNICIAN)));

        assertThat(gate.authorize(Mono.just(adminToken()), contextIn(DESKTOP, "tenant-0")).block().isGranted()).isTrue();
        assertThat(output).doesNotContain("would refuse");

        assertThat(gate.authorize(Mono.just(adminToken()), contextIn(DESKTOP, "tenant-7-1")).block().isGranted()).isTrue();
        assertThat(output).containsOnlyOnce("would refuse MeshCentral session");
    }

    private static AuthorizationContext contextIn(String path, String namespace) {
        return new AuthorizationContext(MockServerWebExchange.from(
                MockServerHttpRequest.get(path).header("X-Tenant-Ns", namespace)));
    }

    @Test
    void shadow_withoutAResolver_logsNothing(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW);

        assertThat(grantedAsToken(gate, DESKTOP)).isTrue();

        assertThat(output).doesNotContain("would refuse").doesNotContain("could not check");
    }

    @ParameterizedTest
    @EnumSource(AccessMode.class)
    void noAuthentication_isRefusedInEveryMode(AccessMode mode) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(mode);

        assertThat(gate.authorize(Mono.empty(), context(DESKTOP)).block().isGranted()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"/ws/tools/meshcentral-server/meshrelay.ashx,true", "/WS/TOOLS/meshcentral-server/meshrelay.ashx,true",
            "/ws/tools/meshcentral-server/sshrelay.ashx,true", "/ws/tools/meshcentral-server/control.ashx,false",
            "/ws/tools/agent/meshcentral-server/meshrelay.ashx,false", "/ws/tools/meshrelay.ashx,false",
            "/tools/meshcentral-server/meshrelay.ashx,false", "/ws/tools//meshrelay.ashx,false"})
    void isMeshCentralSession(String path, boolean session) {
        assertThat(MeshCentralSessionAccess.isMeshCentralSession(path)).isEqualTo(session);
    }

    /** As the shadow converter authenticates a person today: the token, with ROLE_ADMIN from its claim. */
    private static JwtAuthenticationToken adminToken() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject("person-1")
                .claim("userId", "person-1").claim("tenant_id", "tenant-a").claim("roles", List.of("ADMIN"))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    private static boolean grantedAsToken(MeshCentralSessionAccess gate, String path) {
        return gate.authorize(Mono.just(adminToken()), context(path)).block().isGranted();
    }

    private static ReactiveTokenAccess resolvesTo(Access access) {
        return new ReactiveTokenAccess(null, null) {
            @Override
            public Mono<Access> resolve(Jwt jwt) {
                return Mono.just(access);
            }
        };
    }

    private static ReactiveTokenAccess failingResolver() {
        return new ReactiveTokenAccess(null, null) {
            @Override
            public Mono<Access> resolve(Jwt jwt) {
                return Mono.error(new IllegalStateException("store down"));
            }
        };
    }

    private static boolean granted(MeshCentralSessionAccess gate, String path, String... authorities) {
        Authentication caller = new TestingAuthenticationToken("person-1", null, authorities);
        return gate.authorize(Mono.just(caller), context(path)).block().isGranted();
    }

    /** The path goes on the wire exactly as written: no template expansion, no second encoding. */
    private static boolean grantedRaw(MeshCentralSessionAccess gate, String rawPath, String... authorities) {
        Authentication caller = new TestingAuthenticationToken("person-1", null, authorities);
        AuthorizationContext context = new AuthorizationContext(MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.GET, URI.create("http://gateway" + rawPath)).build()));
        return gate.authorize(Mono.just(caller), context).block().isGranted();
    }

    private static AuthorizationContext context(String path) {
        return new AuthorizationContext(MockServerWebExchange.from(MockServerHttpRequest.get(path)));
    }
}
