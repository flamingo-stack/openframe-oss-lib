package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class WipedMachineRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String HOSTNAME = "pc-1";
    private static final Instant WIPED_AT = Instant.parse("2026-12-28T20:15:30.123Z");
    private static final List<DeviceStatus> KEPT = List.of(DeviceStatus.ARCHIVED);

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private MachineWriter machineWriter;
    @Autowired private MachineRepository machines;

    private WipedMachineRepository wipedMachines;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Machine.class);
        wipedMachines = new WipedMachineRepository(machineWriter);
    }

    @Test
    void markWiped_wipedMachine_changesOnlyItsStatus() {
        // setup
        save(DeviceStatus.MANAGED, DeviceWipeState.WIPED);

        // execution
        boolean marked = wipedMachines.markWiped(TENANT_ID, MACHINE_ID, WIPED_AT, KEPT);

        // verifications
        assertThat(marked).isTrue();
        assertThat(stored().getStatus()).isEqualTo(DeviceStatus.WIPED);
        assertThat(stored().getHostname()).isEqualTo(HOSTNAME);
        assertThat(stored().getWipe().getWipedAt()).isEqualTo(WIPED_AT);
    }

    @Test
    void markWiped_keptStatus_isNotOverwritten() {
        // setup
        save(DeviceStatus.ARCHIVED, DeviceWipeState.WIPED);

        // execution
        boolean marked = wipedMachines.markWiped(TENANT_ID, MACHINE_ID, WIPED_AT, KEPT);

        // verifications
        assertNotMarked(marked, DeviceStatus.ARCHIVED);
    }

    @Test
    void markWiped_machineOfAnotherTenant_changesNothing() {
        // setup
        save(DeviceStatus.MANAGED, DeviceWipeState.WIPED);

        // execution
        boolean marked = wipedMachines.markWiped("tenant-2", MACHINE_ID, WIPED_AT, KEPT);

        // verifications
        assertNotMarked(marked, DeviceStatus.MANAGED);
    }

    @Test
    void markWiped_anotherWipe_changesNothing() {
        // setup
        save(DeviceStatus.MANAGED, DeviceWipeState.WIPED);

        // execution
        boolean marked = wipedMachines.markWiped(TENANT_ID, MACHINE_ID, WIPED_AT.minusSeconds(60), KEPT);

        // verifications
        assertNotMarked(marked, DeviceStatus.MANAGED);
    }

    @Test
    void markWiped_wipeStillPending_changesNothing() {
        // setup
        save(DeviceStatus.MANAGED, DeviceWipeState.WIPE_PENDING);

        // execution
        boolean marked = wipedMachines.markWiped(TENANT_ID, MACHINE_ID, WIPED_AT, KEPT);

        // verifications
        assertNotMarked(marked, DeviceStatus.MANAGED);
    }

    private void assertNotMarked(boolean marked, DeviceStatus status) {
        assertThat(marked).isFalse();
        assertThat(stored().getStatus()).isEqualTo(status);
    }

    private Machine stored() {
        return machines.findByMachineId(MACHINE_ID).orElseThrow();
    }

    private void save(DeviceStatus status, DeviceWipeState wipeState) {
        Machine machine = new Machine();
        machine.setTenantId(TENANT_ID);
        machine.setMachineId(MACHINE_ID);
        machine.setHostname(HOSTNAME);
        machine.setStatus(status);
        machine.setWipe(DeviceWipe.builder().state(wipeState).wipedAt(WIPED_AT).build());
        mongoTemplate.save(machine);
    }
}
