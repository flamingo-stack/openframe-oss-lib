package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateDefaultPolicyFactoryTest {

    private static final long SEVEN_DAYS_IN_SECONDS = 604_800L;
    private static final int FIVE_MINUTES_IN_SECONDS = 300;
    private static final List<String> EVERY_ORGANIZATION = null;
    private static final OsUpdateIncidentSettings NO_INCIDENT_DEFAULTS = null;

    private final OsUpdateDefaultPolicyFactory osUpdateDefaultPolicyFactory = new OsUpdateDefaultPolicyFactory();

    @Test
    void create_workstations_enabledPolicyOfWorkstationsOfEveryOrganizationThatRestartsWithinSevenDays() {
        // setup
        OsUpdatePolicy expected = OsUpdatePolicy.builder()
                .name("Workstations")
                .enabled(true)
                .restartDeadlineSeconds(SEVEN_DAYS_IN_SECONDS)
                .restartCountdownSeconds(FIVE_MINUTES_IN_SECONDS)
                .osProductType(OsProductType.WORKSTATION)
                .organizationIds(EVERY_ORGANIZATION)
                .build();

        // execution
        OsUpdatePolicy osUpdatePolicy = osUpdateDefaultPolicyFactory.create(OsProductType.WORKSTATION, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicy).isEqualTo(expected);
    }

    @Test
    void create_servers_enabledPolicyOfServersOfEveryOrganizationWithoutARestartDeadline() {
        // setup
        OsUpdatePolicy expected = OsUpdatePolicy.builder()
                .name("Servers")
                .enabled(true)
                .osProductType(OsProductType.SERVER)
                .organizationIds(EVERY_ORGANIZATION)
                .build();

        // execution
        OsUpdatePolicy osUpdatePolicy = osUpdateDefaultPolicyFactory.create(OsProductType.SERVER, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicy).isEqualTo(expected);
    }

    @Test
    void create_incidentDefaultsOfTheTenant_bothPoliciesStartWithThem() {
        // setup
        OsUpdateIncidentSettings incidentDefaults = OsUpdateIncidentSettings.builder()
                .createIncident(true)
                .severity(OsUpdateIncidentSeverity.CRITICAL)
                .createTicket(true)
                .build();

        // execution
        OsUpdatePolicy workstationsPolicy = osUpdateDefaultPolicyFactory.create(OsProductType.WORKSTATION, incidentDefaults);
        OsUpdatePolicy serversPolicy = osUpdateDefaultPolicyFactory.create(OsProductType.SERVER, incidentDefaults);

        // verifications
        assertThat(workstationsPolicy.getIncidentSettings()).isEqualTo(incidentDefaults);
        assertThat(serversPolicy.getIncidentSettings()).isEqualTo(incidentDefaults);
    }
}
