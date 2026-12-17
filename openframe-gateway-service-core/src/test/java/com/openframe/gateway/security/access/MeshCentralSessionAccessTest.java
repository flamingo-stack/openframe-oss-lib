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
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import reactor.core.publisher.Mono;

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
            "/ws/tools/MESHCENTRAL-SERVER/meshrelay.ashx"})
    void enforce_aSessionOfAnyKindNeedsTheSessionPermission(String path) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, path, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(granted(gate, path, "ROLE_ADMIN", Permissions.REMOTE_SESSIONS_VIEW)).isFalse();
        assertThat(granted(gate, path, "ROLE_ADMIN")).isFalse();
        assertThat(granted(gate, path, Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"/ws/tools/meshcentral-server/control.ashx", "/ws/tools/fleetmdm-server/x",
            "/ws/tools/meshcentral-server/meshrelay.ashx.js", "/ws/tools/other/meshrelay.ashx"})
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
            "/ws/tools/agent/meshcentral-server/meshrelay.ashx,false", "/ws/tools/meshrelay.ashx,false",
            "/tools/meshcentral-server/meshrelay.ashx,false", "/ws/tools//meshrelay.ashx,false"})
    void isMeshCentralSession(String path, boolean session) {
        assertThat(MeshCentralSessionAccess.isMeshCentralSession(path)).isEqualTo(session);
    }

    private static boolean granted(MeshCentralSessionAccess gate, String path, String... authorities) {
        Authentication caller = new TestingAuthenticationToken("person-1", null, authorities);
        return gate.authorize(Mono.just(caller), context(path)).block().isGranted();
    }

    private static AuthorizationContext context(String path) {
        return new AuthorizationContext(MockServerWebExchange.from(MockServerHttpRequest.get(path)));
    }
}
