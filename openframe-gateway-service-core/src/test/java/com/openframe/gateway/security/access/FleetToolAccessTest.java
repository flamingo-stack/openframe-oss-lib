package com.openframe.gateway.security.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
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
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Fleet browser proxy gate on its own: today's rule with the mode off or shadow, each call's permission in enforce,
 * and the shadow log of whom enforce would answer otherwise.
 */
@ExtendWith(OutputCaptureExtension.class)
class FleetToolAccessTest {

    private static final String HOSTS = "/tools/fleetmdm-server/api/latest/fleet/hosts";
    private static final String HOST = "/tools/fleetmdm-server/api/latest/fleet/hosts/12";
    private static final String REFETCH = "/tools/fleetmdm-server/api/latest/fleet/hosts/12/refetch";
    private static final String POLICIES = "/tools/fleetmdm-server/api/latest/fleet/policies";
    private static final String QUERIES = "/tools/fleetmdm-server/api/latest/fleet/queries";
    private static final String RUN = "/tools/fleetmdm-server/api/latest/fleet/queries/run";
    private static final String LABEL = "/tools/fleetmdm-server/api/latest/fleet/labels/id/4";
    private static final String TRIGGER = "/tools/fleetmdm-server/api/latest/fleet/trigger";

    /** Devices View and nothing on Monitoring: the device page's Fleet tabs, not the Monitoring pages. */
    private static final Access DEVICES_ONLY = new Access.WithRole(PrincipalType.STAFF, "6650c0ffee0000000000f001",
            AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW)), CustomerScope.allCustomers());

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"OFF", "SHADOW"})
    void offAndShadow_areAdminAndOwnerOnly(AccessMode mode) {
        FleetToolAccess gate = new FleetToolAccess(mode);

        assertThat(granted(gate, HttpMethod.GET, HOSTS, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, HttpMethod.POST, TRIGGER, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, HttpMethod.GET, HOSTS, Permissions.DEVICES_MANAGE)).isFalse();
        assertThat(granted(gate, HttpMethod.GET, QUERIES, Permissions.MONITORING_MANAGE)).isFalse();
        assertThat(granted(gate, HttpMethod.GET, HOSTS, "ROLE_AGENT")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "GET,    " + HOSTS + ",    DEVICES_VIEW",
            "GET,    " + HOST + ",     DEVICES_VIEW",
            "POST,   " + REFETCH + ",  DEVICES_MANAGE",
            "GET,    " + POLICIES + ", MONITORING_VIEW",
            "POST,   " + POLICIES + ", MONITORING_MANAGE",
            "GET,    " + QUERIES + ",  MONITORING_VIEW",
            "POST,   " + RUN + ",      MONITORING_MANAGE",
            "DELETE, " + LABEL + ",    MONITORING_MANAGE"
    })
    void enforce_eachCallFollowsItsPermission(HttpMethod method, String path, String permission) {
        FleetToolAccess gate = new FleetToolAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, method, path, permission)).isTrue();
        assertThat(granted(gate, method, path, "STAFF")).isFalse();
        assertThat(granted(gate, method, path, "ROLE_ADMIN")).isFalse();
        assertThat(granted(gate, method, path, "ROLE_AGENT")).isFalse();
    }

    @Test
    void enforce_manageBringsView_viewDoesNotWrite() {
        FleetToolAccess gate = new FleetToolAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, HttpMethod.GET, HOST, Permissions.DEVICES_MANAGE)).isTrue();
        assertThat(granted(gate, HttpMethod.GET, QUERIES, Permissions.MONITORING_MANAGE)).isTrue();
        assertThat(granted(gate, HttpMethod.POST, REFETCH, Permissions.DEVICES_VIEW)).isFalse();
        assertThat(granted(gate, HttpMethod.POST, RUN, Permissions.MONITORING_VIEW)).isFalse();
        assertThat(granted(gate, HttpMethod.GET, QUERIES, Permissions.DEVICES_MANAGE)).isFalse();
        assertThat(granted(gate, HttpMethod.GET, HOSTS, Permissions.MONITORING_MANAGE)).isFalse();
    }

    /** A Technician (built-in levels) reads a device's Fleet tabs and works the Monitoring pages. */
    @Test
    void enforce_aTechnician_readsTheDevicePageAndMonitoring() {
        FleetToolAccess gate = new FleetToolAccess(AccessMode.ENFORCE);
        String[] technician = authoritiesOf(Access.staff(BuiltInRole.TECHNICIAN));

        assertThat(granted(gate, HttpMethod.GET, HOST, technician)).isTrue();
        assertThat(granted(gate, HttpMethod.GET, QUERIES, technician)).isTrue();
        assertThat(granted(gate, HttpMethod.POST, RUN, technician)).isTrue();
        assertThat(granted(gate, HttpMethod.POST, TRIGGER, technician)).isFalse();
    }

    @Test
    void enforce_aRoleWithoutMonitoring_isRefusedMonitoringButReadsHosts() {
        FleetToolAccess gate = new FleetToolAccess(AccessMode.ENFORCE);
        String[] devicesOnly = authoritiesOf(DEVICES_ONLY);

        assertThat(granted(gate, HttpMethod.GET, HOST, devicesOnly)).isTrue();
        assertThat(granted(gate, HttpMethod.GET, POLICIES, devicesOnly)).isFalse();
        assertThat(granted(gate, HttpMethod.GET, QUERIES, devicesOnly)).isFalse();
    }

    /** An endpoint no permission maps stays where the proxy was before roles: Admin and Owner. */
    @Test
    void enforce_anUnmappedCall_staysAdminAndOwner() {
        FleetToolAccess gate = new FleetToolAccess(AccessMode.ENFORCE);

        assertThat(granted(gate, HttpMethod.POST, TRIGGER, "ROLE_ADMIN")).isTrue();
        assertThat(granted(gate, HttpMethod.POST, TRIGGER, Permissions.MONITORING_MANAGE, Permissions.DEVICES_MANAGE,
                Permissions.SETTINGS_MANAGE)).isFalse();
        assertThat(granted(gate, HttpMethod.GET, "/tools/fleetmdm-server/api/latest/fleet/teams",
                Permissions.MONITORING_MANAGE)).isFalse();
    }

    /** Encoded and dot-segment spellings never borrow a permission: they stay Admin and Owner. */
    @ParameterizedTest
    @CsvSource({
            "/tools/fleetmdm-server/api/latest/fleet/%68osts",
            "/tools/fleetmdm-server/api/latest/fleet/hosts/..%2Fpolicies",
            "/tools/fleetmdm-server/api/latest/fleet/hosts/%2E%2E/policies",
            "/tools/fleetmdm-server/api/latest/fleet/policies/%2E%2E/hosts",
            "/tools/fleetmdm-server/api/latest/fleet/hosts/../../../../../meshcentral-server/x",
            "/tools/%66leetmdm-server/api/latest/fleet/hosts",
            "/tools/fleetmdm-server/api/latest/fleet/hosts;a=b"
    })
    void enforce_aSpellingThatDisagrees_staysAdminAndOwner(String rawPath) {
        FleetToolAccess gate = new FleetToolAccess(AccessMode.ENFORCE);

        assertThat(grantedRaw(gate, rawPath, Permissions.DEVICES_MANAGE, Permissions.MONITORING_MANAGE)).isFalse();
        assertThat(grantedRaw(gate, rawPath, "ROLE_ADMIN")).isTrue();
    }

    @Test
    void enforce_noAuthentication_isRefused() {
        FleetToolAccess gate = new FleetToolAccess(AccessMode.ENFORCE);

        assertThat(gate.authorize(Mono.empty(), context(HttpMethod.GET, HOST)).block().isGranted()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "GET, " + HOST + ", DEVICES_VIEW",
            "GET, " + QUERIES + ", MONITORING_VIEW",
            "POST, " + RUN + ", MONITORING_MANAGE"
    })
    void permissionOf_aPlainSpelling(HttpMethod method, String path, String permission) {
        assertThat(FleetToolAccess.permissionOf(context(method, path).getExchange().getRequest())).contains(permission);
    }

    @Test
    void permissionOf_anUnmappedCall_isEmpty() {
        assertThat(FleetToolAccess.permissionOf(context(HttpMethod.POST, TRIGGER).getExchange().getRequest()))
                .isEqualTo(Optional.empty());
    }

    @ParameterizedTest
    @EnumSource(value = BuiltInRole.class, names = {"ADMIN", "OWNER"})
    void shadow_anAdminOrTheOwner_logsNothing(BuiltInRole role, CapturedOutput output) {
        FleetToolAccess gate = shadowResolvingTo(Access.staff(role));

        assertThat(grantedAsToken(gate, HttpMethod.POST, RUN, true)).isTrue();
        assertThat(grantedAsToken(gate, HttpMethod.GET, HOST, true)).isTrue();

        assertThat(output).doesNotContain("Access shadow");
    }

    /** A token that still says ADMIN whose role holds no Monitoring: today admits it, enforce would not. */
    @Test
    void shadow_aRoleWithoutMonitoringTodayAdmits_logsWouldRefuse(CapturedOutput output) {
        FleetToolAccess gate = shadowResolvingTo(DEVICES_ONLY);

        assertThat(grantedAsToken(gate, HttpMethod.GET, QUERIES, true)).isTrue();
        assertThat(grantedAsToken(gate, HttpMethod.GET, HOST, true)).isTrue();

        assertThat(output).contains("Access shadow: would refuse Fleet call GET " + QUERIES
                + " for person-1: no MONITORING_VIEW");
        assertThat(output).doesNotContain("Fleet call GET " + HOST);
    }

    /** A Technician today refuses whom enforce would admit: logged, and still refused. */
    @Test
    void shadow_aTechnicianTodayRefuses_logsWouldAdmit(CapturedOutput output) {
        FleetToolAccess gate = shadowResolvingTo(Access.staff(BuiltInRole.TECHNICIAN));

        assertThat(grantedAsToken(gate, HttpMethod.GET, HOST, false)).isFalse();
        assertThat(grantedAsToken(gate, HttpMethod.POST, RUN, false)).isFalse();

        assertThat(output).contains("Access shadow: would admit Fleet call GET " + HOST + " for person-1: DEVICES_VIEW");
        assertThat(output).contains("Access shadow: would admit Fleet call POST " + RUN
                + " for person-1: MONITORING_MANAGE");
    }

    /** An unmapped call needs ROLE_ADMIN in both modes, so shadow does not even resolve the caller. */
    @Test
    void shadow_anUnmappedCall_isNotResolved(CapturedOutput output) {
        FleetToolAccess gate = new FleetToolAccess(AccessModes.global(AccessMode.SHADOW), failingResolver());

        assertThat(grantedAsToken(gate, HttpMethod.POST, TRIGGER, true)).isTrue();

        assertThat(output).doesNotContain("Access shadow");
    }

    @Test
    void shadow_aLookupThatFails_isLoggedAndKeepsTodaysAnswer(CapturedOutput output) {
        FleetToolAccess gate = new FleetToolAccess(AccessModes.global(AccessMode.SHADOW), failingResolver());

        assertThat(grantedAsToken(gate, HttpMethod.GET, HOST, true)).isTrue();
        assertThat(grantedAsToken(gate, HttpMethod.GET, HOST, false)).isFalse();

        assertThat(output).contains("Access shadow: could not check DEVICES_VIEW for Fleet call GET " + HOST);
    }

    @Test
    void shadow_aLookupThatHangs_answersAfterTheShadowTimeout() {
        ReactiveTokenAccess hangs = new ReactiveTokenAccess(null, null) {
            @Override
            public Mono<Access> resolve(Jwt jwt) {
                return Mono.never();
            }
        };
        FleetToolAccess gate = new FleetToolAccess(AccessModes.global(AccessMode.SHADOW), hangs);

        assertThat(gate.authorize(Mono.just(token(true)), context(HttpMethod.GET, HOST))
                .block(AccessAwareJwtConverter.SHADOW_TIMEOUT.plus(Duration.ofSeconds(5))).isGranted()).isTrue();
    }

    @Test
    void shadow_withoutAResolver_logsNothing(CapturedOutput output) {
        FleetToolAccess gate = new FleetToolAccess(AccessModes.global(AccessMode.SHADOW), null);

        assertThat(grantedAsToken(gate, HttpMethod.GET, QUERIES, true)).isTrue();
        assertThat(grantedAsToken(gate, HttpMethod.GET, QUERIES, false)).isFalse();

        assertThat(output).doesNotContain("Access shadow");
    }

    private static FleetToolAccess shadowResolvingTo(Access access) {
        ReactiveTokenAccess resolver = new ReactiveTokenAccess(null, null) {
            @Override
            public Mono<Access> resolve(Jwt jwt) {
                return Mono.just(access);
            }
        };
        return new FleetToolAccess(AccessModes.global(AccessMode.SHADOW), resolver);
    }

    private static ReactiveTokenAccess failingResolver() {
        return new ReactiveTokenAccess(null, null) {
            @Override
            public Mono<Access> resolve(Jwt jwt) {
                return Mono.error(new IllegalStateException("store down"));
            }
        };
    }

    /** As the enforce converter grants them: the access's catalogue authorities, Manage without its View. */
    private static String[] authoritiesOf(Access access) {
        return access.authorities().toArray(String[]::new);
    }

    /** As the shadow converter authenticates a person today: the token, with ROLE_ADMIN only if its claim says so. */
    private static JwtAuthenticationToken token(boolean admin) {
        Jwt jwt = Tokens.person(Tokens.TENANT, admin ? new String[] {"ADMIN"} : new String[0]);
        Jwt person = Jwt.withTokenValue(jwt.getTokenValue()).headers(h -> h.putAll(jwt.getHeaders()))
                .claims(c -> c.putAll(jwt.getClaims())).subject("person-1").build();
        List<GrantedAuthority> authorities = admin ? List.of(new SimpleGrantedAuthority("ROLE_ADMIN")) : List.of();
        return new JwtAuthenticationToken(person, authorities);
    }

    private static boolean grantedAsToken(FleetToolAccess gate, HttpMethod method, String path, boolean admin) {
        return gate.authorize(Mono.just(token(admin)), context(method, path)).block().isGranted();
    }

    private static boolean granted(FleetToolAccess gate, HttpMethod method, String path, String... authorities) {
        Authentication caller = new TestingAuthenticationToken("person-1", null, authorities);
        return gate.authorize(Mono.just(caller), context(method, path)).block().isGranted();
    }

    /** The path goes on the wire exactly as written: no template expansion, no second encoding. */
    private static boolean grantedRaw(FleetToolAccess gate, String rawPath, String... authorities) {
        Authentication caller = new TestingAuthenticationToken("person-1", null, authorities);
        AuthorizationContext context = new AuthorizationContext(MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.GET, URI.create("http://gateway" + rawPath)).build()));
        return gate.authorize(Mono.just(caller), context).block().isGranted();
    }

    private static AuthorizationContext context(HttpMethod method, String path) {
        return new AuthorizationContext(MockServerWebExchange.from(MockServerHttpRequest.method(method, path).build()));
    }
}
