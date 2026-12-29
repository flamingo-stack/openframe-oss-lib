package com.openframe.gateway.security.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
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

/** The device status read keeping a person limited to some customers to their devices (CU-17tkuw6jdu2). */
class MeshCentralToolAccessDeviceScopeTest {

    private static final String DEVICE_STATUS = "/tools/meshcentral-server/api/deviceStatus";
    private static final String MINE = "node//mine0000";
    private static final String THEIRS = "node//theirs00";
    private static final CustomerScope ORG_A = CustomerScope.of(Set.of("org-a"));
    private static final Access LIMITED_TECHNICIAN = new Access.WithRole(PrincipalType.STAFF,
            BuiltInRole.TECHNICIAN.getId(), BuiltInRole.TECHNICIAN.getTemplateLevels(), ORG_A);

    private final MeshCentralDeviceScope devices = mock(MeshCentralDeviceScope.class);
    private final MeshCentralToolAccess gate = new MeshCentralToolAccess(AccessModes.global(AccessMode.ENFORCE), devices);

    MeshCentralToolAccessDeviceScopeTest() {
        when(devices.includes(eq(ORG_A), any(), eq(MINE))).thenReturn(Mono.just(true));
        when(devices.includes(eq(ORG_A), any(), eq(THEIRS))).thenReturn(Mono.just(false));
        when(devices.includes(eq(ORG_A), any(), eq("node//broken00"))).thenReturn(Mono.error(new IllegalStateException("down")));
    }

    @Test
    void aLimitedPerson_readsTheirDevice() {
        assertThat(granted(DEVICE_STATUS + "?id=" + MINE, enforced(LIMITED_TECHNICIAN))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"?id=" + THEIRS, "", "?id=" + MINE + "&id=" + THEIRS, "?id=" + MINE + "&id%5B%5D=" + THEIRS,
            "?id=node//broken00"})
    void aLimitedPerson_isRefusedAnotherCustomersDeviceNoSingleDeviceOrAFailingLookup(String query) {
        assertThat(granted(DEVICE_STATUS + query, enforced(LIMITED_TECHNICIAN))).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = BuiltInRole.class, names = {"ADMIN", "TECHNICIAN"})
    void everyCustomer_isNotLookedUp(BuiltInRole role) {
        MeshCentralDeviceScope untouched = mock(MeshCentralDeviceScope.class);
        MeshCentralToolAccess everyCustomerGate = new MeshCentralToolAccess(AccessModes.global(AccessMode.ENFORCE), untouched);

        assertThat(everyCustomerGate.authorize(Mono.just(enforced(Access.staff(role))),
                context(DEVICE_STATUS + "?id=" + THEIRS)).block().isGranted()).isTrue();

        verifyNoInteractions(untouched);
    }

    /** Off and shadow are today's Admin rule, with no lookup; the rest of the tool surface is never looked up. */
    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"OFF", "SHADOW"})
    void offAndShadow_lookNothingUp(AccessMode mode) {
        MeshCentralToolAccess todays = new MeshCentralToolAccess(AccessModes.global(mode), devices);

        assertThat(todays.authorize(Mono.just(legacyAdmin()), context(DEVICE_STATUS + "?id=" + THEIRS)).block()
                .isGranted()).isTrue();
        assertThat(gate.authorize(Mono.just(enforced(LIMITED_TECHNICIAN)), context("/tools/meshcentral-server/api/users"))
                .block().isGranted()).isFalse();

        verifyNoInteractions(devices);
    }

    private boolean granted(String pathAndQuery, Authentication caller) {
        return gate.authorize(Mono.just(caller), context(pathAndQuery)).block().isGranted();
    }

    private static AuthorizationContext context(String pathAndQuery) {
        return new AuthorizationContext(MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.GET, URI.create("http://gateway" + pathAndQuery)).build()));
    }

    private static Authentication enforced(Access access) {
        return new AccessJwtAuthentication(legacyAdmin(), access, AccessAwareJwtConverter.ROLE_PREFIX);
    }

    private static JwtAuthenticationToken legacyAdmin() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject("person-1")
                .claim("userId", "person-1").claim("roles", List.of("ADMIN"))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }
}
