package com.openframe.security.access;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every endpoint of the Fleet allowlists on SaaS (base, dev, qa, stage and prod) mapped to its permission, and the
 * spellings that map to none.
 */
class FleetPermissionsTest {

    @ParameterizedTest
    @CsvSource({
            "GET,    /api/latest/fleet/hosts,                 DEVICES_VIEW",
            "GET,    /api/v1/fleet/hosts/12,                  DEVICES_VIEW",
            "GET,    /api/latest/fleet/hosts/identifier/abc,  DEVICES_VIEW",
            "GET,    /api/latest/fleet/hosts/12/software,     DEVICES_VIEW",
            "GET,    /api/latest/fleet/hosts/12/queries,      DEVICES_VIEW",
            "HEAD,   /api/latest/fleet/hosts,                 DEVICES_VIEW",
            "POST,   /api/latest/fleet/hosts/12/refetch,      DEVICES_MANAGE",
            "GET,    /api/latest/fleet/policies,              MONITORING_VIEW",
            "GET,    /api/latest/fleet/policies/3,            MONITORING_VIEW",
            "GET,    /api/v1/fleet/policies/count,            MONITORING_VIEW",
            "GET,    /api/v1/fleet/policies/3/hosts,          MONITORING_VIEW",
            "POST,   /api/latest/fleet/policies,              MONITORING_MANAGE",
            "PATCH,  /api/latest/fleet/policies/3,            MONITORING_MANAGE",
            "POST,   /api/latest/fleet/policies/delete,       MONITORING_MANAGE",
            "PUT,    /api/v1/fleet/policies/3/hosts,          MONITORING_MANAGE",
            "GET,    /api/latest/fleet/labels,                MONITORING_VIEW",
            "POST,   /api/latest/fleet/labels,                MONITORING_MANAGE",
            "DELETE, /api/latest/fleet/labels/id/4,           MONITORING_MANAGE",
            "GET,    /api/latest/fleet/queries,               MONITORING_VIEW",
            "GET,    /api/latest/fleet/queries/5,             MONITORING_VIEW",
            "GET,    /api/latest/fleet/queries/5/report,      MONITORING_VIEW",
            "GET,    /api/v1/fleet/queries/5/hosts,           MONITORING_VIEW",
            "POST,   /api/latest/fleet/queries,               MONITORING_MANAGE",
            "POST,   /api/latest/fleet/queries/run,           MONITORING_MANAGE",
            "PATCH,  /api/latest/fleet/queries/5,             MONITORING_MANAGE",
            "DELETE, /api/latest/fleet/queries/id/5,          MONITORING_MANAGE",
            "PUT,    /api/v1/fleet/queries/5/hosts,           MONITORING_MANAGE",
            "get,    /api/latest/fleet/hosts/,                DEVICES_VIEW"
    })
    void everyAllowlistedResourceMapsToItsArea(String method, String toolPath, String permission) {
        assertThat(FleetPermissions.permissionFor(method, toolPath)).contains(permission);
    }

    /** Not a mapped resource, or not spelled plainly: no permission opens it. */
    @ParameterizedTest
    @CsvSource({
            "POST, /api/latest/fleet/trigger",
            "GET,  /api/latest/fleet/software",
            "GET,  /api/latest/fleet/teams",
            "GET,  /api/latest/fleet",
            "GET,  /api/latest/fleet/",
            "GET,  /api//fleet/hosts",
            "GET,  /api/latest/fleet/Hosts",
            "GET,  /api/latest/fleet/%68osts",
            "GET,  /api/latest/fleet/hosts;x=1",
            "GET,  /api/latest/fleet/hosts/../policies",
            "GET,  /api/latest/fleet/hosts/./12",
            "GET,  /api/../api/latest/fleet/hosts",
            "GET,  /x/api/latest/fleet/hosts",
            "GET,  /fleet/hosts",
            "GET,  api/latest/fleet/hosts",
            "GET,  ''"
    })
    void anythingElseMapsToNothing(String method, String toolPath) {
        assertThat(FleetPermissions.permissionFor(method, toolPath)).isEmpty();
    }
}
