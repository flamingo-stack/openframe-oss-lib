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
 * these callers are hand-made: {@code ROLE_ADMIN} with and without the session permission, and the permission alone
 * (a Technician or a custom role in enforce).
 */
@ExtendWith(OutputCaptureExtension.class)
class MeshCentralSessionAccessTest {

    private static final String DESKTOP = "/ws/tools/meshcentral-server/meshrelay.ashx?p=2";
    private static final String TERMINAL = "/ws/tools/meshcentral-server/meshrelay.ashx?p=1";
    private static final String FILES = "/ws/tools/meshcentral-server/meshrelay.ashx?p=5";
    private static final String CONTROL = "/ws/tools/meshcentral-server/control.ashx";

    /** A custom role that sees remote sessions but cannot open one, and manages nothing that makes it Admin. */
    private static final Access WITHOUT_SESSIONS = new Access.WithRole(PrincipalType.STAFF, "6650c0ffee0000000000c003",
            AccessLevels.of(Map.of(Area.DEVICES, Level.MANAGE, Area.REMOTE_SESSIONS, Level.VIEW)),
            CustomerScope.allCustomers());

    @ParameterizedTest
    @CsvSource({DESKTOP, TERMINAL, FILES, "/ws/tools/meshcentral-server/MeshRelay.ashx/",
            "/ws/tools/MESHCENTRAL-SERVER/meshrelay.ashx", "/ws/tools/meshcentral-server/sshrelay.ashx",
            "/ws/tools/meshcentral-server/sshterminalrelay.ashx", "/ws/tools/meshcentral-server/sshfilesrelay.ashx",
            "/ws/tools/meshcentral-server/mstscrelay.ashx", "/ws/tools/meshcentral-server/devicefile.ashx",
            "/ws/tools/meshcentral-server/ipkvm.ashx", "/ws/tools/meshcentral-server/ipkvm.ashx/control.ashx",
            "/ws/tools/meshcentral-server/webrelay.ashx", "/ws/tools/meshcentral-server/localrelay.ashx",
            "/ws/tools/meshcentral-server/something-new.ashx", "/ws/tools/meshcentral-server/meshrelay.ashx.js",
            "/ws/tools/meshcentral-server/tenant-1/control.ashx"})
    void enforce_everyMeshCentralSocketButControl_followsTheSessionPermission(String path) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(granted(gate, path, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(granted(gate, path, "STAFF", Permissions.DEVICES_MANAGE, Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(granted(gate, path, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_VIEW)).isFalse();
        assertThat(granted(gate, path, "ROLE_ADMIN")).isFalse();
        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_VIEW)).isFalse();
        assertThat(granted(gate, path, "STAFF", Permissions.DEVICES_MANAGE)).isFalse();
        assertThat(granted(gate, path, "ROLE_AGENT")).isFalse();
    }

    /**
     * Encoded and dot-segment spellings the tool proxy decodes to a MeshCentral relay, every form still naming
     * MeshCentral: the proxy reads {@code URI.getPath()}, so the gate must too, or these would pass on
     * {@code ROLE_ADMIN} alone.
     */
    @ParameterizedTest
    @CsvSource({"/ws/tools/meshcentral-server/meshrelay%2Eashx", "/ws/tools/meshcentral-server/meshrelay%2eashx?p=2",
            "/ws/tools/meshcentral-server/x/../meshrelay.ashx", "/ws/tools/meshcentral-server/./meshrelay.ashx",
            "/ws/tools/meshcentral-server/meshrelay.ashx%2F", "/ws/tools/meshcentral-server/control.ashx/../meshrelay.ashx"})
    void enforce_encodedSpellingsOfARelay_needTheSessionPermission(String rawPath) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE);

        assertThat(grantedRaw(gate, rawPath, Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(grantedRaw(gate, rawPath, "ROLE_ADMIN")).isFalse();
    }

    /**
     * Spellings that name a MeshCentral session on one form of the path and something else on another (another tool,
     * or the control channel): neither relaxed rule applies, even with the allowlist enforcing, so a session there needs today's {@code ROLE_ADMIN} and the session permission, and the permission
     * alone opens nothing (it must not reach Fleet or another tool through MeshCentral's rule).
     */
    @ParameterizedTest
    @CsvSource({"/ws/tools/%6Deshcentral-server/meshrelay.ashx", "/ws/tools/meshcentral-server%2Fmeshrelay.ashx",
            "/ws/tools/fleetmdm-server/../meshcentral-server/meshrelay.ashx",
            "/ws/tools/meshcentral-server/../fleetmdm-server/x", "/ws/tools/meshcentral-server/%2E%2E/fleetmdm-server/x",
            "/ws/tools/MeshCentral-Server/../../ws/tools/fleetmdm-server/x",
            "/ws/tools/meshcentral-server/control%2Eashx", "/ws/tools/meshcentral-server/control%2eashx/",
            "/ws/tools/meshcentral-server/meshrelay.ashx/../control.ashx",
            "/ws/tools/meshcentral-server/x/%2E%2E/control.ashx"})
    void enforce_spellingsThatDisagree_needAdminAndTheSessionPermission(String rawPath) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE, null, true);

        assertThat(grantedRaw(gate, rawPath, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(grantedRaw(gate, rawPath, Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
        assertThat(grantedRaw(gate, rawPath, "ROLE_ADMIN")).isFalse();
    }

    /** The control channel the remote window needs: today's Admin and Owner, or anyone with the session permission. */
    @ParameterizedTest
    @CsvSource({"/ws/tools/meshcentral-server/control.ashx", "/ws/tools/meshcentral-server/Control.ashx/",
            "/ws/tools/MESHCENTRAL-SERVER/control.ashx?auth=x"})
    void enforce_theControlChannel_takesAdminOrTheSessionPermission(String path) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE, null, true);

        assertThat(granted(gate, path, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_VIEW)).isFalse();
        assertThat(granted(gate, path, "STAFF", Permissions.DEVICES_MANAGE)).isFalse();
        assertThat(granted(gate, path, "ROLE_AGENT")).isFalse();
    }

    /**
     * With the control command allowlist off or only logging, the channel relays every MeshCentral site-admin command
     * verbatim, so it stays today's Admin and Owner.
     */
    @ParameterizedTest
    @CsvSource({"/ws/tools/meshcentral-server/control.ashx", "/ws/tools/meshcentral-server/Control.ashx/"})
    void enforce_theControlChannelWithoutTheEnforcingAllowlist_staysAdminOnly(String path) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE, null, false);

        assertThat(granted(gate, path, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
        assertThat(granted(gate, DESKTOP, Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
    }

    /** An encoded or dot-segment spelling of the control channel is not the control channel: today's rule. */
    @ParameterizedTest
    @CsvSource({"/ws/tools/%6Deshcentral-server/control.ashx",
            "/ws/tools/fleetmdm-server/../meshcentral-server/control.ashx",
            "/ws/tools/fleetmdm-server%2F..%2Fmeshcentral-server/control.ashx"})
    void enforce_encodedSpellingsOfControl_keepTodaysRule(String rawPath) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE, null, true);

        assertThat(grantedRaw(gate, rawPath, "ROLE_ADMIN")).isTrue();
        assertThat(grantedRaw(gate, rawPath, Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"/ws/tools/fleetmdm-server/x", "/ws/tools/other/meshrelay.ashx",
            "/ws/tools/agent/meshcentral-server/agent.ashx", "/ws/tools/meshcentral-server"})
    void enforce_otherToolSockets_keepTodaysRule(String path) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, path, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"OFF", "SHADOW"})
    void offAndShadow_areTodaysRuleAlone(AccessMode mode) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(mode);

        for (String path : new String[] {DESKTOP, TERMINAL, FILES, CONTROL, "/ws/tools/fleetmdm-server/x"}) {
            assertThat(granted(gate, path, "ROLE_ADMIN")).isTrue();
            assertThat(granted(gate, path, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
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
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, resolvesTo(Access.staff(role)), true);

        assertThat(grantedAsToken(gate, DESKTOP)).isTrue();

        assertThat(output).doesNotContain("would refuse MeshCentral session").doesNotContain("could not check");
    }

    /** A role without Remote sessions Manage whose token still says ADMIN: today admits it, enforce would not. */
    @ParameterizedTest
    @CsvSource({DESKTOP, CONTROL})
    void shadow_aRoleWithoutRemoteSessionsManage_logsWouldRefuse(String path, CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, resolvesTo(WITHOUT_SESSIONS), true);

        assertThat(grantedAsToken(gate, path)).isTrue();

        assertThat(output).containsOnlyOnce("would refuse MeshCentral session");
    }

    /** A Technician holds Remote sessions Manage, which is all enforce asks of a session or the control channel. */
    @ParameterizedTest
    @CsvSource({DESKTOP, TERMINAL, FILES, CONTROL})
    void shadow_aTechnician_logsNothing(String path, CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW,
                resolvesTo(Access.staff(BuiltInRole.TECHNICIAN)), true);

        assertThat(grantedAsToken(gate, path)).isTrue();

        assertThat(output).doesNotContain("would refuse").doesNotContain("could not check");
    }

    /** On a spelling that disagrees on the tool, enforce still asks for ADMIN too, which a Technician has not. */
    @Test
    void shadow_aTechnicianOnASpellingThatDisagreesOnTheTool_logsWouldRefuse(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW,
                resolvesTo(Access.staff(BuiltInRole.TECHNICIAN)), true);

        assertThat(gate.authorize(Mono.just(adminToken()), rawContext("/ws/tools/%6Deshcentral-server/meshrelay.ashx"))
                .block().isGranted()).isTrue();

        assertThat(output).containsOnlyOnce("would refuse MeshCentral session");
    }

    /** An Admin always holds every area at Manage, so the built-in roles and a role without the permission do. */
    @ParameterizedTest
    @CsvSource({"SESSION, true, true, true, false", "CONTROL, true, true, true, false",
            "CONTROL, false, true, false, false", "AMBIGUOUS_SESSION, true, true, false, false",
            "OTHER, true, true, false, false"})
    void wouldEnforceAdmit(MeshCentralSessionAccess.Socket socket, boolean controlFilterEnforcing, boolean admin,
                           boolean technician, boolean withoutSessions) {
        assertThat(MeshCentralSessionAccess.wouldEnforceAdmit(socket, Access.staff(BuiltInRole.ADMIN),
                controlFilterEnforcing)).as("admin").isEqualTo(admin);
        assertThat(MeshCentralSessionAccess.wouldEnforceAdmit(socket, Access.staff(BuiltInRole.TECHNICIAN),
                controlFilterEnforcing)).as("technician").isEqualTo(technician);
        assertThat(MeshCentralSessionAccess.wouldEnforceAdmit(socket, WITHOUT_SESSIONS, controlFilterEnforcing))
                .as("without sessions").isEqualTo(withoutSessions);
    }

    @Test
    void shadow_aCallerTodaysRuleRefuses_isNotChecked(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, failingResolver(), true);

        assertThat(granted(gate, DESKTOP, "ROLE_AGENT")).isFalse();

        assertThat(output).doesNotContain("would refuse").doesNotContain("could not check");
    }

    @Test
    void shadow_aLookupThatFails_isLoggedAndKeepsTodaysAnswer(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, failingResolver(), true);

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
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW, hangs, true);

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
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(modes, resolvesTo(WITHOUT_SESSIONS), true);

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

    @ParameterizedTest
    @CsvSource({"/ws/tools/meshcentral-server/meshrelay.ashx, /ws/tools/meshcentral-server/meshrelay.ashx, SESSION",
            "/ws/tools/meshcentral-server/control.ashx, /ws/tools/meshcentral-server/control.ashx, CONTROL",
            "/ws/tools/%6Deshcentral-server/control.ashx, /ws/tools/meshcentral-server/control.ashx, OTHER",
            "/ws/tools/%6Deshcentral-server/meshrelay.ashx, /ws/tools/meshcentral-server/meshrelay.ashx, AMBIGUOUS_SESSION",
            "/ws/tools/meshcentral-server/../fleetmdm-server/x, /ws/tools/meshcentral-server/../fleetmdm-server/x, AMBIGUOUS_SESSION",
            "/ws/tools/meshcentral-server/control%2Eashx, /ws/tools/meshcentral-server/control.ashx, AMBIGUOUS_SESSION",
            "/ws/tools/fleetmdm-server/x, /ws/tools/fleetmdm-server/x, OTHER"})
    void socketOf(String rawPath, String decodedPath, MeshCentralSessionAccess.Socket socket) {
        assertThat(MeshCentralSessionAccess.socketOf(rawPath, decodedPath)).isEqualTo(socket);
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
        return gate.authorize(Mono.just(caller), rawContext(rawPath)).block().isGranted();
    }

    private static AuthorizationContext rawContext(String rawPath) {
        return new AuthorizationContext(MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.GET, URI.create("http://gateway" + rawPath)).build()));
    }

    private static AuthorizationContext context(String path) {
        return new AuthorizationContext(MockServerWebExchange.from(MockServerHttpRequest.get(path)));
    }
}
