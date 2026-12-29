package com.openframe.gateway.security.access;

import com.openframe.security.access.AccessMode;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpMethod;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import reactor.core.publisher.Mono;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code /tools/**} HTTP gate on its own: Admin and Owner on every tool, except the MeshCentral device status
 * read the remote-session pages make, which in enforce also takes Remote sessions Manage.
 */
class MeshCentralToolAccessTest {

    private static final String DEVICE_STATUS = "/tools/meshcentral-server/api/deviceStatus?id=node//abc";

    @ParameterizedTest
    @CsvSource({DEVICE_STATUS, "/tools/meshcentral-server/api/deviceStatus", "/tools/meshcentral-server/api/devicestatus/",
            "/tools/meshcentral-server/API/DEVICESTATUS?id=x"})
    void enforce_theDeviceStatusRead_takesAdminOrTheSessionPermission(String path) {
        MeshCentralToolAccess gate = new MeshCentralToolAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, HttpMethod.GET, path, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, HttpMethod.GET, path, "STAFF", Permissions.REMOTE_SESSIONS_MANAGE)).isTrue();
        assertThat(granted(gate, HttpMethod.GET, path, Permissions.REMOTE_SESSIONS_VIEW)).isFalse();
        assertThat(granted(gate, HttpMethod.GET, path, "STAFF", Permissions.DEVICES_MANAGE)).isFalse();
        assertThat(granted(gate, HttpMethod.GET, path, "ROLE_AGENT")).isFalse();
    }

    /** Fleet, every other tool and the rest of MeshCentral's HTTP surface: Admin and Owner only, in enforce too. */
    @ParameterizedTest
    @CsvSource({"GET, /tools/fleetmdm-server/api/v1/fleet/hosts", "POST, /tools/fleetmdm-server/api/v1/fleet/queries/run",
            "GET, /tools/tactical-rmm/api/agents", "GET, /tools/meshcentral-server/api/users",
            "GET, /tools/meshcentral-server/", "GET, /tools/meshcentral-server/generate-msh",
            "GET, /tools/meshcentral-server/api/deviceStatus/x", "GET, /tools/meshcentral-server/health",
            "POST, /tools/meshcentral-server/api/deviceStatus", "DELETE, /tools/meshcentral-server/api/deviceStatus",
            "GET, /tools/MESHCENTRAL-SERVER/api/deviceStatus", "GET, /tools/meshcentral-server/api/deviceStatus.json"})
    void enforce_everythingElse_isAdminOnly(HttpMethod method, String path) {
        MeshCentralToolAccess gate = new MeshCentralToolAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, method, path, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, method, path, "STAFF", Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
    }

    /**
     * Encoded and dot-segment spellings: the proxy routes on the decoded path, so a spelling that decodes to the
     * device status read is not opened (no legitimate caller sends one), and one that decodes to another tool or
     * another MeshCentral endpoint must not borrow the device status rule.
     */
    @ParameterizedTest
    @CsvSource({"/tools/%6Deshcentral-server/api/deviceStatus", "/tools/meshcentral-server/api%2FdeviceStatus",
            "/tools/meshcentral-server/api/deviceStatu%73", "/tools/meshcentral-server/x/../api/deviceStatus",
            "/tools/meshcentral-server/./api/deviceStatus", "/tools/meshcentral-server/api/deviceStatus/../../users",
            "/tools/fleetmdm-server/../meshcentral-server/api/deviceStatus",
            "/tools/meshcentral-server/../fleetmdm-server/api/v1/fleet/hosts",
            "/tools/meshcentral-server%2F..%2Ffleetmdm-server/api/deviceStatus",
            "/tools/meshcentral-server/api/deviceStatus;x=1", "/tools/meshcentral-server//api/deviceStatus"})
    void enforce_encodedSpellings_stayAdminOnly(String rawPath) {
        MeshCentralToolAccess gate = new MeshCentralToolAccess(AccessMode.ENFORCE);

        assertThat(grantedRaw(gate, rawPath, "ROLE_ADMIN")).isTrue();
        assertThat(grantedRaw(gate, rawPath, "STAFF", Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"OFF", "SHADOW"})
    void offAndShadow_areAdminOnlyEverywhere(AccessMode mode) {
        MeshCentralToolAccess gate = new MeshCentralToolAccess(mode);

        for (String path : new String[] {DEVICE_STATUS, "/tools/fleetmdm-server/api/v1/fleet/hosts"}) {
            assertThat(granted(gate, HttpMethod.GET, path, "ROLE_ADMIN")).isTrue();
            assertThat(granted(gate, HttpMethod.GET, path, "STAFF", Permissions.REMOTE_SESSIONS_MANAGE)).isFalse();
            assertThat(granted(gate, HttpMethod.GET, path, "ROLE_AGENT")).isFalse();
        }
    }

    @ParameterizedTest
    @EnumSource(AccessMode.class)
    void noAuthentication_isRefusedInEveryMode(AccessMode mode) {
        MeshCentralToolAccess gate = new MeshCentralToolAccess(mode);

        assertThat(gate.authorize(Mono.empty(), context(HttpMethod.GET, DEVICE_STATUS)).block().isGranted()).isFalse();
    }

    /** A tenant in enforce under a global off: only that tenant's device status reads take the permission. */
    @Test
    void perTenantEnforce_opensOnlyThatTenantsRequests() {
        AccessModes modes = AccessModes.of(new MockEnvironment()
                .withProperty("openframe.gateway.tenant-routing.enabled", "true")
                .withProperty("openframe.access.tenant-modes.tenant-7-1", "enforce"));
        MeshCentralToolAccess gate = new MeshCentralToolAccess(modes);
        Authentication technician = new TestingAuthenticationToken("person-1", null, "STAFF",
                Permissions.REMOTE_SESSIONS_MANAGE);

        assertThat(gate.authorize(Mono.just(technician), contextIn(DEVICE_STATUS, "tenant-7-1")).block().isGranted())
                .isTrue();
        assertThat(gate.authorize(Mono.just(technician), contextIn(DEVICE_STATUS, "tenant-0")).block().isGranted())
                .isFalse();
    }

    private static boolean granted(MeshCentralToolAccess gate, HttpMethod method, String path, String... authorities) {
        Authentication caller = new TestingAuthenticationToken("person-1", null, authorities);
        return gate.authorize(Mono.just(caller), context(method, path)).block().isGranted();
    }

    /** The path goes on the wire exactly as written: no template expansion, no second encoding. */
    private static boolean grantedRaw(MeshCentralToolAccess gate, String rawPath, String... authorities) {
        Authentication caller = new TestingAuthenticationToken("person-1", null, authorities);
        AuthorizationContext context = new AuthorizationContext(MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.GET, URI.create("http://gateway" + rawPath)).build()));
        return gate.authorize(Mono.just(caller), context).block().isGranted();
    }

    private static AuthorizationContext context(HttpMethod method, String path) {
        return new AuthorizationContext(MockServerWebExchange.from(MockServerHttpRequest.method(method, path)));
    }

    private static AuthorizationContext contextIn(String path, String namespace) {
        return new AuthorizationContext(MockServerWebExchange.from(
                MockServerHttpRequest.get(path).header("X-Tenant-Ns", namespace)));
    }
}
