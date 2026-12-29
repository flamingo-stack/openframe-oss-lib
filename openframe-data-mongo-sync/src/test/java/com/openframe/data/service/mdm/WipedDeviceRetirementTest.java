package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WipedDeviceRetirementTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final Instant WIPED_AT = Instant.parse("2026-12-28T20:15:30.123Z");

    @Mock private MachineRepository machines;
    @Mock private MachineWriter machineWriter;
    @Mock private FleetHostDeletionRequests fleetHostDeletionRequests;
    @InjectMocks private WipedDeviceRetirement retirement;

    @Test
    void retire_wipedDevice_queuesItsFleetHostAndWritesOnlyTheStatus() {
        // setup
        Machine wiped = givenMachine(DeviceWipeState.WIPED);

        // execution
        retirement.retire(TENANT_ID, MACHINE_ID, WIPED_AT);

        // verifications
        verify(fleetHostDeletionRequests).request(wiped);
        ArgumentCaptor<MachineUpdate> update = ArgumentCaptor.forClass(MachineUpdate.class);
        verify(machineWriter).update(eq(MACHINE_ID), any(Criteria.class), update.capture());
        assertThat(update.getValue().paths()).containsExactly("status");
        update.getValue().applyTo(wiped);
        assertThat(wiped.getStatus()).isEqualTo(DeviceStatus.WIPED);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceWipeState.class, mode = EnumSource.Mode.EXCLUDE, names = "WIPED")
    void retire_wipeNotFinished_changesNothing(DeviceWipeState state) {
        // setup
        givenMachine(state);

        // execution
        retirement.retire(TENANT_ID, MACHINE_ID, WIPED_AT);

        // verifications
        verifyNoInteractions(machineWriter, fleetHostDeletionRequests);
    }

    @Test
    void retire_resultOfAnEarlierWipe_changesNothing() {
        // setup
        givenMachine(DeviceWipeState.WIPED);

        // execution
        retirement.retire(TENANT_ID, MACHINE_ID, WIPED_AT.minusSeconds(60));

        // verifications
        verifyNoInteractions(machineWriter, fleetHostDeletionRequests);
    }

    @Test
    void retire_unknownDevice_changesNothing() {
        // setup
        when(machines.findOnPrimaryByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        retirement.retire(TENANT_ID, MACHINE_ID, WIPED_AT);

        // verifications
        verifyNoInteractions(machineWriter, fleetHostDeletionRequests);
    }

    private Machine givenMachine(DeviceWipeState state) {
        Machine machine = new Machine();
        machine.setTenantId(TENANT_ID);
        machine.setMachineId(MACHINE_ID);
        machine.setStatus(DeviceStatus.MANAGED);
        machine.setWipe(DeviceWipe.builder().state(state).wipedAt(WIPED_AT).build());
        when(machines.findOnPrimaryByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.of(machine));
        return machine;
    }
}
