package com.openframe.gateway.security.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The MeshCentral gate keeping a person limited to some customers to their devices (CU-17tkuw6jdu2): sessions by
 * their {@code nodeid}, the control channel by the guard it leaves for the socket.
 */
@ExtendWith(OutputCaptureExtension.class)
class MeshCentralSessionAccessDeviceScopeTest {

    private static final String RELAY = "/ws/tools/meshcentral-server/meshrelay.ashx";
    private static final String CONTROL = "/ws/tools/meshcentral-server/control.ashx";
    private static final String MINE = "node//mine0000";
    private static final String THEIRS = "node//theirs00";
    private static final CustomerScope ORG_A = CustomerScope.of(Set.of("org-a"));

    /** A Technician (Remote sessions Manage) limited to one customer. */
    private static final Access LIMITED_TECHNICIAN = new Access.WithRole(PrincipalType.STAFF,
            BuiltInRole.TECHNICIAN.getId(), BuiltInRole.TECHNICIAN.getTemplateLevels(), ORG_A);

    private final MeshCentralDeviceScope devices = mock(MeshCentralDeviceScope.class);

    MeshCentralSessionAccessDeviceScopeTest() {
        when(devices.includes(eq(ORG_A), any(), eq(MINE))).thenReturn(Mono.just(true));
        when(devices.includes(eq(ORG_A), any(), eq(THEIRS))).thenReturn(Mono.just(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"p=2", "p=1", "p=5", "browser=1&p=2&id=relay-1&auth=cookie"})
    void enforce_aLimitedPersonsSessionOnTheirDevice_isGranted(String query) {
        assertThat(enforce(RELAY + "?" + query + "&nodeid=" + MINE, enforced(LIMITED_TECHNICIAN))).isTrue();
    }

    @Test
    void enforce_aLimitedPersonsSessionOnAnotherCustomersDevice_isRefused(CapturedOutput output) {
        assertThat(enforce(RELAY + "?p=2&nodeid=" + THEIRS, enforced(LIMITED_TECHNICIAN))).isFalse();

        assertThat(output).contains("Refused MeshCentral session").contains(THEIRS);
    }

    /** A device named twice, in Express's array spelling, or not at all: MeshCentral may read another one. */
    @ParameterizedTest
    @ValueSource(strings = {"?p=2", "?p=2&nodeid=" + MINE + "&nodeid=" + THEIRS,
            "?p=2&nodeid=" + MINE + "&nodeid%5B%5D=" + THEIRS, "?p=2&nodeid=" + MINE + "&nodeid[x]=" + THEIRS})
    void enforce_aLimitedPersonsSessionNamingNoSingleDevice_isRefused(String query) {
        assertThat(enforce(RELAY + query, enforced(LIMITED_TECHNICIAN))).isFalse();
    }

    @Test
    void enforce_aLookupThatFails_refusesALimitedPerson(CapturedOutput output) {
        when(devices.includes(eq(ORG_A), any(), eq("node//broken00"))).thenReturn(Mono.error(new IllegalStateException("down")));

        assertThat(enforce(RELAY + "?p=2&nodeid=node//broken00", enforced(LIMITED_TECHNICIAN))).isFalse();

        assertThat(output).contains("could not read the customer of device node//broken00");
    }

    /** People with every customer are not looked up, so a failing store never cuts them. */
    @ParameterizedTest
    @EnumSource(value = BuiltInRole.class, names = {"ADMIN", "OWNER", "TECHNICIAN"})
    void enforce_everyCustomer_isNotLookedUp(BuiltInRole role) {
        MeshCentralDeviceScope failing = mock(MeshCentralDeviceScope.class);
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessModes.global(AccessMode.ENFORCE), null, true,
                failing);

        assertThat(gate.authorize(Mono.just(enforced(Access.staff(role))), context(RELAY + "?nodeid=" + THEIRS))
                .block().isGranted()).isTrue();

        verifyNoInteractions(failing);
    }

    /** The legacy role alone still opens no session: the permission is checked before the device. */
    @Test
    void enforce_withoutThePermission_isRefusedBeforeTheLookup() {
        Access withoutSessions = new Access.WithRole(PrincipalType.STAFF, "6650c0ffee0000000000c003",
                BuiltInRole.READ_ONLY.getTemplateLevels(), ORG_A);

        assertThat(enforce(RELAY + "?nodeid=" + MINE, enforced(withoutSessions))).isFalse();
    }

    @Test
    void enforce_theControlChannel_leavesAGuardForALimitedPerson() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(CONTROL).header("X-Tenant-Id", "tenant-1"));

        assertThat(gate(AccessMode.ENFORCE).authorize(Mono.just(enforced(LIMITED_TECHNICIAN)),
                new AuthorizationContext(exchange)).block().isGranted()).isTrue();

        assertThat(MeshCentralDeviceGuard.of(exchange)).hasValueSatisfying(guard -> {
            assertThat(guard.mode()).isEqualTo(AccessMode.ENFORCE);
            assertThat(guard.scope()).isEqualTo(ORG_A);
            assertThat(guard.caller()).isEqualTo("person-1");
            assertThat(guard.tenantId()).isEqualTo("tenant-1");
        });
        verifyNoInteractions(devices);
    }

    @ParameterizedTest
    @EnumSource(value = BuiltInRole.class, names = {"ADMIN", "TECHNICIAN"})
    void enforce_theControlChannel_leavesNoGuardForEveryCustomer(BuiltInRole role) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(CONTROL));

        assertThat(gate(AccessMode.ENFORCE).authorize(Mono.just(enforced(Access.staff(role))),
                new AuthorizationContext(exchange)).block().isGranted()).isTrue();

        assertThat(MeshCentralDeviceGuard.of(exchange)).isEmpty();
    }

    /** Shadow answers with today's rule and logs the device a limited person would be refused. */
    @Test
    void shadow_aLimitedPersonOnAnotherCustomersDevice_isLoggedAndAdmitted(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessModes.global(AccessMode.SHADOW),
                resolvesTo(LIMITED_TECHNICIAN), true, devices);

        assertThat(gate.authorize(Mono.just(adminToken()), context(RELAY + "?p=2&nodeid=" + THEIRS)).block().isGranted())
                .isTrue();

        assertThat(output).containsOnlyOnce("Access shadow: would refuse MeshCentral device " + THEIRS)
                .doesNotContain("would refuse MeshCentral session");
    }

    @Test
    void shadow_aLimitedPersonOnTheirDevice_logsNothing(CapturedOutput output) {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessModes.global(AccessMode.SHADOW),
                resolvesTo(LIMITED_TECHNICIAN), true, devices);

        assertThat(gate.authorize(Mono.just(adminToken()), context(RELAY + "?p=2&nodeid=" + MINE)).block().isGranted())
                .isTrue();

        assertThat(output).doesNotContain("would refuse");
    }

    @Test
    void shadow_aFailingDeviceLookup_isLoggedAndKeepsTodaysAnswer(CapturedOutput output) {
        when(devices.includes(eq(ORG_A), any(), eq("node//broken00"))).thenReturn(Mono.error(new IllegalStateException("down")));
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessModes.global(AccessMode.SHADOW),
                resolvesTo(LIMITED_TECHNICIAN), true, devices);

        assertThat(gate.authorize(Mono.just(adminToken()), context(RELAY + "?nodeid=node//broken00")).block().isGranted())
                .isTrue();

        assertThat(output).contains("Access shadow: could not check the customer of MeshCentral device node//broken00");
    }

    @Test
    void shadow_theControlChannel_leavesAShadowGuardForALimitedPerson() {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessModes.global(AccessMode.SHADOW),
                resolvesTo(LIMITED_TECHNICIAN), true, devices);
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(CONTROL));

        assertThat(gate.authorize(Mono.just(adminToken()), new AuthorizationContext(exchange)).block().isGranted()).isTrue();

        assertThat(MeshCentralDeviceGuard.of(exchange)).hasValueSatisfying(
                guard -> assertThat(guard.mode()).isEqualTo(AccessMode.SHADOW));
    }

    /** Off is today's rule alone: no access resolved, no device looked up, no guard. */
    @Test
    void off_looksNothingUp() {
        MeshCentralSessionAccess gate = new MeshCentralSessionAccess(AccessModes.global(AccessMode.OFF),
                resolvesTo(LIMITED_TECHNICIAN), true, devices);
        MockServerWebExchange control = MockServerWebExchange.from(MockServerHttpRequest.get(CONTROL));

        assertThat(gate.authorize(Mono.just(adminToken()), context(RELAY + "?nodeid=" + THEIRS)).block().isGranted())
                .isTrue();
        assertThat(gate.authorize(Mono.just(adminToken()), new AuthorizationContext(control)).block().isGranted())
                .isTrue();

        assertThat(MeshCentralDeviceGuard.of(control)).isEmpty();
        verifyNoInteractions(devices);
    }

    private boolean enforce(String pathAndQuery, Authentication caller) {
        return gate(AccessMode.ENFORCE).authorize(Mono.just(caller), context(pathAndQuery)).block().isGranted();
    }

    private MeshCentralSessionAccess gate(AccessMode mode) {
        return new MeshCentralSessionAccess(AccessModes.global(mode), null, true, devices);
    }

    /** The query goes on the wire as written, so the bracket spellings reach the gate as a client sends them. */
    private static AuthorizationContext context(String pathAndQuery) {
        return new AuthorizationContext(MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.GET, URI.create("http://gateway" + pathAndQuery.replace("[", "%5B")
                        .replace("]", "%5D"))).build()));
    }

    /** As the enforce converter authenticates a person: the token with the resolved access. */
    private static Authentication enforced(Access access) {
        return new AccessJwtAuthentication(adminToken(), access, AccessAwareJwtConverter.ROLE_PREFIX);
    }

    private static JwtAuthenticationToken adminToken() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject("person-1")
                .claim("userId", "person-1").claim("tenant_id", "tenant-a").claim("roles", List.of("ADMIN"))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    private static ReactiveTokenAccess resolvesTo(Access access) {
        return new ReactiveTokenAccess(null, null) {
            @Override
            public Mono<Access> resolve(Jwt jwt) {
                return Mono.just(access);
            }
        };
    }
}
