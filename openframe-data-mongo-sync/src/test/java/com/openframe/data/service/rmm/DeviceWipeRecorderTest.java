package com.openframe.data.service.rmm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.DeviceWipeRecorder;
import org.springframework.data.mongodb.core.query.Criteria;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceWipeRecorderTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "m-1";
    private static final String ERROR = "refused";
    private static final Instant AT = Instant.parse("2026-12-01T10:15:30Z");

    @Mock private MachineWriter machineWriter;
    @Mock private DeletedMachineCleanup machineCleanup;

    @InjectMocks
    private DeviceWipeRecorder recorder;

    @Test
    void recordWiped_wipeOfTheDevice_completesItThenCleansTheDeviceUp() {
        // setup
        Optional<MachineWriteResult> machine = Optional.of(new MachineWriteResult(new Machine(), new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(machine);

        // execution
        boolean recorded = recorder.recordWiped(TENANT_ID, MACHINE_ID, AT);

        // verifications
        assertThat(recorded).isTrue();
        InOrder order = inOrder(machineWriter, machineCleanup);
        order.verify(machineWriter).update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class));
        order.verify(machineCleanup).cleanUpWipedMachine(TENANT_ID, MACHINE_ID);
    }

    @Test
    void recordWiped_noMatchingWipe_cleansNothingUp() {
        // setup
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(Optional.empty());

        // execution
        boolean recorded = recorder.recordWiped(TENANT_ID, MACHINE_ID, AT);

        // verifications
        assertThat(recorded).isFalse();
        verifyNoInteractions(machineCleanup);
    }

    @Test
    void recordWiped_cleanupFails_propagatesForARetry() {
        // setup
        Optional<MachineWriteResult> machine = Optional.of(new MachineWriteResult(new Machine(), new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(machine);
        IllegalStateException failure = new IllegalStateException("Mongo is down");
        doThrow(failure).when(machineCleanup).cleanUpWipedMachine(TENANT_ID, MACHINE_ID);

        // execution / verifications
        assertThatThrownBy(() -> recorder.recordWiped(TENANT_ID, MACHINE_ID, AT)).isSameAs(failure);
    }

    @Test
    void recordFailed_pendingWipe_failsItAndLeavesTheDeviceData() {
        // setup
        Optional<MachineWriteResult> machine = Optional.of(new MachineWriteResult(new Machine(), new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(machine);

        // execution
        boolean recorded = recorder.recordFailed(TENANT_ID, MACHINE_ID, ERROR, AT);

        // verifications
        assertThat(recorded).isTrue();
        verifyNoInteractions(machineCleanup);
    }

    @Test
    void recordFailed_noMatchingWipe_reportsIt() {
        // setup
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(Optional.empty());

        // execution
        boolean recorded = recorder.recordFailed(TENANT_ID, MACHINE_ID, ERROR, AT);

        // verifications
        assertThat(recorded).isFalse();
    }
}
