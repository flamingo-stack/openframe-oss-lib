package com.openframe.gateway.security.access;

import com.openframe.security.access.AccessMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The two rules per mode, on bare authorities. */
class StaffRouteAccessTest {

    private static final AuthorizationContext CONTEXT =
            new AuthorizationContext(MockServerWebExchange.from(MockServerHttpRequest.get("/api/graphql")));

    @ParameterizedTest(name = "{0} {1}: staff={2} staffOrDevice={3}")
    @CsvSource({
            "OFF, ROLE_ADMIN, true, true",
            "OFF, ROLE_AGENT, false, true",
            "OFF, STAFF, false, false",
            "OFF, ROLE_STAFF, false, false",
            "OFF, SCOPE_STAFF, false, false",
            "OFF, DEVICES_VIEW, false, false",
            "SHADOW, ROLE_ADMIN, true, true",
            "SHADOW, ROLE_AGENT, false, true",
            "SHADOW, STAFF, false, false",
            "ENFORCE, STAFF, true, true",
            "ENFORCE, ROLE_AGENT, false, true",
            "ENFORCE, ROLE_ADMIN, false, false",
            "ENFORCE, ROLE_STAFF, false, false",
            "ENFORCE, DEVICE, false, false",
            "ENFORCE, API_KEY, false, false",
            "ENFORCE, DEVICES_MANAGE, false, false"
    })
    void eachModeGrantsOn(AccessMode mode, String authority, boolean staff, boolean staffOrDevice) {
        StaffRouteAccess access = new StaffRouteAccess(mode);
        Authentication caller = new TestingAuthenticationToken("caller", null, authority);
        caller.setAuthenticated(true);

        assertThat(granted(access.staff(), caller)).as("staff").isEqualTo(staff);
        assertThat(granted(access.staffOrDevice(), caller)).as("staffOrDevice").isEqualTo(staffOrDevice);
    }

    @Test
    void anUnauthenticatedCallerIsRefusedInEveryMode() {
        for (AccessMode mode : AccessMode.values()) {
            StaffRouteAccess access = new StaffRouteAccess(mode);
            Authentication anonymous = new TestingAuthenticationToken("anonymous", null, "STAFF", "ROLE_ADMIN");
            anonymous.setAuthenticated(false);

            assertThat(granted(access.staff(), anonymous)).as("%s staff", mode).isFalse();
            assertThat(granted(access.staffOrDevice(), anonymous)).as("%s staffOrDevice", mode).isFalse();
        }
    }

    @Test
    void aModeIsRequired() {
        assertThatThrownBy(() -> new StaffRouteAccess(null)).isInstanceOf(NullPointerException.class);
    }

    private static boolean granted(ReactiveAuthorizationManager<AuthorizationContext> manager, Authentication caller) {
        return Boolean.TRUE.equals(manager.authorize(Mono.just(caller), CONTEXT)
                .map(decision -> decision.isGranted())
                .defaultIfEmpty(false)
                .block());
    }
}
