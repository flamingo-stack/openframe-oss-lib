package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.FleetHostDeletion;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.FleetHostDeletionRepository;
import com.openframe.data.repository.device.mdm.WipedMachineRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.machine.MachineWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class WipedDeviceRetirementIT extends BaseMongoIntegrationTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ENROLLMENT_ID = "enrollment-1";
    private static final long HOST_ID = 1615L;
    private static final Instant WIPED_AT = Instant.parse("2026-12-28T20:15:30.123Z");

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private MachineWriter machineWriter;
    @Autowired private MachineRepository machines;

    private WipedDeviceRetirement retirement;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Machine.class);
        mongoTemplate.dropCollection(FleetHostDeletion.class);
        ToolConnection connection = new ToolConnection();
        connection.setAgentToolId(String.valueOf(HOST_ID));
        connection.setStatus(ConnectionStatus.CONNECTED);
        ToolConnectionRepository connections = mock(ToolConnectionRepository.class);
        when(connections.findByMachineIdAndToolType(MACHINE_ID, ToolType.FLEET_MDM)).thenReturn(Optional.of(connection));
        FleetHostDeletionRequests requests = new FleetHostDeletionRequests(connections,
                new FleetHostDeletionRepository(mongoTemplate));
        retirement = new WipedDeviceRetirement(machines, new WipedMachineRepository(machineWriter), requests);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "MANAGED", "PENDING_DELETION", "WIPED"})
    void retire_wipedDevice_turnsWipedAndItsFleetHostIsQueued(DeviceStatus status) {
        // setup
        saveWiped(status);

        // execution
        retirement.retire(TENANT_ID, MACHINE_ID, WIPED_AT);

        // verifications
        assertThat(storedStatus()).isEqualTo(DeviceStatus.WIPED);
        assertThat(queued())
                .extracting(FleetHostDeletion::getMachineId, FleetHostDeletion::getEnrollmentId,
                        FleetHostDeletion::getFleetHostId)
                .containsExactly(MACHINE_ID, ENROLLMENT_ID, HOST_ID);
    }

    @Test
    void retire_archivedDevice_staysArchivedAndItsFleetHostIsQueued() {
        // setup
        saveWiped(DeviceStatus.ARCHIVED);

        // execution
        retirement.retire(TENANT_ID, MACHINE_ID, WIPED_AT);

        // verifications
        assertThat(storedStatus()).isEqualTo(DeviceStatus.ARCHIVED);
        assertThat(queued()).isNotNull();
    }

    @Test
    void retire_deviceOfAnotherTenant_changesNothing() {
        // setup
        saveWiped(DeviceStatus.MANAGED);

        // execution
        retirement.retire("tenant-2", MACHINE_ID, WIPED_AT);

        // verifications
        assertThat(storedStatus()).isEqualTo(DeviceStatus.MANAGED);
        assertThat(mongoTemplate.findAll(FleetHostDeletion.class)).isEmpty();
    }

    private void saveWiped(DeviceStatus status) {
        Machine machine = new Machine();
        machine.setTenantId(TENANT_ID);
        machine.setMachineId(MACHINE_ID);
        machine.setEnrollmentId(ENROLLMENT_ID);
        machine.setOsType(OsType.WINDOWS);
        machine.setStatus(status);
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).wipedAt(WIPED_AT).build());
        mongoTemplate.save(machine);
    }

    private DeviceStatus storedStatus() {
        return machines.findByMachineId(MACHINE_ID).orElseThrow().getStatus();
    }

    private FleetHostDeletion queued() {
        return mongoTemplate.findById(FleetHostDeletion.idOf(TENANT_ID, MACHINE_ID), FleetHostDeletion.class);
    }
}
