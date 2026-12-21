package com.openframe.gateway.security.access;

import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import com.openframe.gateway.security.GatewaySecurityConfig;
import com.openframe.security.access.AccessMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The three rules per mode and NATS subject filter state, on bare authorities, and how the bean reads that state. */
class StaffRouteAccessTest {

    private static final AuthorizationContext CONTEXT =
            new AuthorizationContext(MockServerWebExchange.from(MockServerHttpRequest.get("/api/graphql")));

    @ParameterizedTest(name = "{0} natsFilterEnforcing={1} {2}: staff={3} staffOrDevice={4} nats={5}")
    @CsvSource({
            "OFF, true, ROLE_ADMIN, true, true, true",
            "OFF, true, ROLE_AGENT, false, true, true",
            "OFF, true, STAFF, false, false, false",
            "OFF, true, ROLE_STAFF, false, false, false",
            "OFF, true, SCOPE_STAFF, false, false, false",
            "OFF, true, DEVICES_VIEW, false, false, false",
            "OFF, false, ROLE_ADMIN, true, true, true",
            "OFF, false, STAFF, false, false, false",
            "SHADOW, true, ROLE_ADMIN, true, true, true",
            "SHADOW, true, ROLE_AGENT, false, true, true",
            "SHADOW, true, STAFF, false, false, false",
            "ENFORCE, true, STAFF, true, true, true",
            "ENFORCE, true, ROLE_AGENT, false, true, true",
            "ENFORCE, true, ROLE_ADMIN, false, false, false",
            "ENFORCE, true, ROLE_STAFF, false, false, false",
            "ENFORCE, true, DEVICE, false, false, false",
            "ENFORCE, true, API_KEY, false, false, false",
            "ENFORCE, true, DEVICES_MANAGE, false, false, false",
            "ENFORCE, false, STAFF, true, true, false",
            "ENFORCE, false, ROLE_ADMIN, false, false, true",
            "ENFORCE, false, ROLE_AGENT, false, true, true"
    })
    void eachModeGrantsOn(AccessMode mode, boolean natsFilterEnforcing, String authority, boolean staff, boolean staffOrDevice,
                          boolean nats) {
        StaffRouteAccess access = new StaffRouteAccess(mode, natsFilterEnforcing);
        Authentication caller = new TestingAuthenticationToken("caller", null, authority);
        caller.setAuthenticated(true);

        assertThat(granted(access.staff(), caller)).as("staff").isEqualTo(staff);
        assertThat(granted(access.staffOrDevice(), caller)).as("staffOrDevice").isEqualTo(staffOrDevice);
        assertThat(granted(access.nats(), caller)).as("nats").isEqualTo(nats);
    }

    @Test
    void anUnauthenticatedCallerIsRefusedInEveryMode() {
        for (AccessMode mode : AccessMode.values()) {
            StaffRouteAccess access = new StaffRouteAccess(mode, true);
            Authentication anonymous = new TestingAuthenticationToken("anonymous", null, "STAFF", "ROLE_ADMIN");
            anonymous.setAuthenticated(false);

            assertThat(granted(access.staff(), anonymous)).as("%s staff", mode).isFalse();
            assertThat(granted(access.staffOrDevice(), anonymous)).as("%s staffOrDevice", mode).isFalse();
            assertThat(granted(access.nats(), anonymous)).as("%s nats", mode).isFalse();
        }
    }

    /** The bean reads the filter's two switches: observing (enabled, not enforcing) relays what it would refuse. */
    @ParameterizedTest(name = "enabled={0} enforce={1}: a person reaches NATS={2}")
    @CsvSource({
            "true, true, true",
            "true, false, false",
            "false, true, false",
            "false, false, false"
    })
    void inEnforce_aPersonReachesNatsOnlyWhileTheFilterIsEnabledAndEnforcing(boolean enabled, boolean enforce,
                                                                             boolean reaches) {
        NatsSubjectFilterProperties filter = new NatsSubjectFilterProperties();
        filter.setEnabled(enabled);
        filter.setEnforce(enforce);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("natsSubjectFilterProperties", filter);
        Authentication person = new TestingAuthenticationToken("person", null, StaffRouteAccess.STAFF);
        person.setAuthenticated(true);

        StaffRouteAccess access = new GatewaySecurityConfig().staffRouteAccess(
                new MockEnvironment().withProperty("openframe.access.mode", "enforce"),
                beans.getBeanProvider(NatsSubjectFilterProperties.class));

        assertThat(granted(access.nats(), person)).isEqualTo(reaches);
        assertThat(granted(access.staff(), person)).isTrue();
    }

    @Test
    void aGatewayWithoutTheFilterProperties_keepsNatsForAdminsAndDevices() {
        Authentication person = new TestingAuthenticationToken("person", null, StaffRouteAccess.STAFF);
        person.setAuthenticated(true);

        StaffRouteAccess access = new GatewaySecurityConfig().staffRouteAccess(
                new MockEnvironment().withProperty("openframe.access.mode", "enforce"),
                new StaticListableBeanFactory().getBeanProvider(NatsSubjectFilterProperties.class));

        assertThat(granted(access.nats(), person)).isFalse();
    }

    @Test
    void aModeIsRequired() {
        assertThatThrownBy(() -> new StaffRouteAccess(null, true)).isInstanceOf(NullPointerException.class);
    }

    private static boolean granted(ReactiveAuthorizationManager<AuthorizationContext> manager, Authentication caller) {
        return Boolean.TRUE.equals(manager.authorize(Mono.just(caller), CONTEXT)
                .map(decision -> decision.isGranted())
                .defaultIfEmpty(false)
                .block());
    }
}
