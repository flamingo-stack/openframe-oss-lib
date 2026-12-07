package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateDefaultPolicyFactoryTest {

    private static final List<String> MACHINE_IDS = List.of("machine-1", "machine-2");
    private static final long SEVEN_DAYS_IN_SECONDS = 604_800L;
    private static final int FIVE_MINUTES_IN_SECONDS = 300;
    private static final List<String> EVERY_ORGANIZATION = null;

    private final OsUpdateDefaultPolicyFactory osUpdateDefaultPolicyFactory = new OsUpdateDefaultPolicyFactory();

    @Test
    void create_workstations_enabledPolicyOfWorkstationsOfEveryOrganizationThatRestartsWithinSevenDays() {
        // setup
        OsUpdatePolicy expected = OsUpdatePolicy.builder()
                .name("Workstations")
                .enabled(true)
                .restartDeadlineSeconds(SEVEN_DAYS_IN_SECONDS)
                .restartCountdownSeconds(FIVE_MINUTES_IN_SECONDS)
                .machineIds(MACHINE_IDS)
                .osProductType(OsProductType.WORKSTATION)
                .organizationIds(EVERY_ORGANIZATION)
                .build();

        // execution
        OsUpdatePolicy osUpdatePolicy = osUpdateDefaultPolicyFactory.create(OsProductType.WORKSTATION, MACHINE_IDS);

        // verifications
        assertThat(osUpdatePolicy).isEqualTo(expected);
    }

    @Test
    void create_servers_enabledPolicyOfServersOfEveryOrganizationWithoutARestartDeadline() {
        // setup
        OsUpdatePolicy expected = OsUpdatePolicy.builder()
                .name("Servers")
                .enabled(true)
                .machineIds(MACHINE_IDS)
                .osProductType(OsProductType.SERVER)
                .organizationIds(EVERY_ORGANIZATION)
                .build();

        // execution
        OsUpdatePolicy osUpdatePolicy = osUpdateDefaultPolicyFactory.create(OsProductType.SERVER, MACHINE_IDS);

        // verifications
        assertThat(osUpdatePolicy).isEqualTo(expected);
    }
}
