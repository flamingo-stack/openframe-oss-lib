package com.openframe.gateway.security.access;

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
import java.util.concurrent.atomic.AtomicInteger;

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

    @Test
    void shadow_logsACallerTheSessionPermissionWouldRefuse(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW);

        assertThat(granted(gate, DESKTOP, "ROLE_ADMIN")).isTrue();

        assertThat(output).containsOnlyOnce("would refuse MeshCentral session");
    }

    @Test
    void shadow_logsACheckThatFailedAndKeepsTodaysAnswer(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.SHADOW);
        AtomicInteger reads = new AtomicInteger();
        Authentication admin = new TestingAuthenticationToken("person-1", null, "ROLE_ADMIN");
        Mono<Authentication> failsOnSecondRead = Mono.defer(() -> reads.getAndIncrement() == 0
                ? Mono.just(admin)
                : Mono.error(new IllegalStateException("context lost")));

        assertThat(gate.authorize(failsOnSecondRead, context(DESKTOP)).block().isGranted()).isTrue();

        assertThat(output).containsOnlyOnce("could not check REMOTE_SESSIONS_MANAGE");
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
