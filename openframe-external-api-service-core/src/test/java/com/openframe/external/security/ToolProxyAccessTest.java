package com.openframe.external.security;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ToolProxyAccessTest {

    private static final String FLEET = "fleetmdm-server";
    private static final String ROOT = "/tools/fleetmdm-server/api/latest/fleet";

    private final ToolProxyAccess access = new ToolProxyAccess();

    @ParameterizedTest
    @CsvSource({
            "GET,    /hosts,                     DEVICES_VIEW",
            "GET,    /hosts/12/software,         DEVICES_VIEW",
            "HEAD,   /hosts,                     DEVICES_VIEW",
            "POST,   /hosts/12/refetch,          DEVICES_MANAGE",
            "GET,    /policies/count,            MONITORING_VIEW",
            "PATCH,  /policies/3,                MONITORING_MANAGE",
            "POST,   /queries/run,               MONITORING_MANAGE",
            "DELETE, /labels/id/4,               MONITORING_MANAGE",
            "GET,    /labels,                    MONITORING_VIEW",
            "GET,    /software,                  SETTINGS_MANAGE",
            "GET,    '',                         SETTINGS_MANAGE",
            "GET,    /%68osts,                   SETTINGS_MANAGE",
            "GET,    /hosts/../policies,         SETTINGS_MANAGE",
            "POST,   /trigger,                   SETTINGS_MANAGE"
    })
    void fleetCallsNeedTheirArea(String method, String path, String permission) {
        assertThat(ToolProxyAccess.permissionFor(FLEET, method, ROOT + path)).isEqualTo(permission);
    }

    @Test
    void anotherToolNeedsSettingsManage() {
        assertThat(ToolProxyAccess.permissionFor("meshcentral-server", "GET", "/tools/meshcentral-server/fleet/hosts"))
                .isEqualTo(Permissions.SETTINGS_MANAGE);
    }

    @Test
    void manageImpliesView() {
        Authentication key = key(Permissions.DEVICES_MANAGE);

        assertThat(access.canCall(FLEET, "GET", ROOT + "/hosts", key)).isTrue();
        assertThat(access.canCall(FLEET, "POST", ROOT + "/hosts/1/refetch", key)).isTrue();
    }

    @Test
    void viewDoesNotWrite() {
        Authentication key = key(Permissions.MONITORING_VIEW);

        assertThat(access.canCall(FLEET, "GET", ROOT + "/policies", key)).isTrue();
        assertThat(access.canCall(FLEET, "POST", ROOT + "/policies", key)).isFalse();
        assertThat(access.canCall(FLEET, "GET", ROOT + "/hosts", key)).isFalse();
    }

    @Test
    void keyLimitedToSomeCustomersIsRefusedEveryFleetCall() {
        Authentication key = accessKey(CustomerScope.of(Set.of("customer-a")));

        assertThat(access.canCall(FLEET, "GET", ROOT + "/hosts", key)).isFalse();
        assertThat(access.canCall(FLEET, "GET", ROOT + "/queries", key)).isFalse();
        assertThat(access.canCall(FLEET, "POST", ROOT + "/queries/run", key)).isFalse();
    }

    @Test
    void keyWithEveryCustomerFollowsItsRole() {
        Authentication key = accessKey(CustomerScope.allCustomers());

        assertThat(access.canCall(FLEET, "GET", ROOT + "/hosts", key)).isTrue();
        assertThat(access.canCall(FLEET, "POST", ROOT + "/queries/run", key)).isTrue();
    }

    @Test
    void noAuthenticationIsRefused() {
        assertThat(access.canCall(FLEET, "GET", ROOT + "/hosts", null)).isFalse();
    }

    private static Authentication key(String... authorities) {
        TestingAuthenticationToken token = new TestingAuthenticationToken("key", null, authorities);
        token.setAuthenticated(true);
        return token;
    }

    private static Authentication accessKey(CustomerScope scope) {
        AuthPrincipal owner = AuthPrincipal.builder().id("key-owner").roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.API_KEY, "custom-role", AccessLevels.highest(), scope);
        return new AccessAuthentication(owner, null, access);
    }
}
