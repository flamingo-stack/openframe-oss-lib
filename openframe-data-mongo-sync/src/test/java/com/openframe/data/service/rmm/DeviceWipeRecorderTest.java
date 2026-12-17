package com.openframe.data.service.rmm;

import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.DeviceWipeRecorder;
import com.openframe.data.service.mdm.MdmDeviceEventRecorder;
import org.springframework.data.mongodb.core.query.Criteria;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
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
import static org.mockito.Mockito.verify;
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
    @Mock private MdmDeviceEventRecorder eventRecorder;

    @Captor private ArgumentCaptor<MdmDeviceEventEntry> events;

    @InjectMocks
    private DeviceWipeRecorder recorder;

    @Test
    void recordWiped_wipeOfTheDevice_completesItThenCleansTheDeviceUp() {
        // setup
        Optional<MachineWriteResult> machine = Optional.of(new MachineWriteResult(wipeRequested(), new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(machine);

        // execution
        boolean recorded = recorder.recordWiped(TENANT_ID, MACHINE_ID, AT);

        // verifications
        assertThat(recorded).isTrue();
        InOrder order = inOrder(machineWriter, eventRecorder, machineCleanup);
        order.verify(machineWriter).update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class));
        order.verify(eventRecorder).record(events.capture());
        order.verify(machineCleanup).cleanUpWipedMachine(TENANT_ID, MACHINE_ID);
        MdmDeviceEventEntry event = events.getValue();
        assertThat(event.getId()).isEqualTo("wipe-1:WIPED");
        assertThat(event.getType()).isEqualTo(MdmDeviceEventType.WIPED);
        assertThat(event.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(event.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(event.getAt()).isEqualTo(AT);
        assertThat(event.getByUserId()).isNull();
    }

    @Test
    void recordWiped_noMatchingWipe_cleansNothingUp() {
        // setup
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(Optional.empty());

        // execution
        boolean recorded = recorder.recordWiped(TENANT_ID, MACHINE_ID, AT);

        // verifications
        assertThat(recorded).isFalse();
        verifyNoInteractions(machineCleanup, eventRecorder);
    }

    @Test
    void recordWiped_cleanupFails_propagatesForARetry() {
        // setup
        Optional<MachineWriteResult> machine = Optional.of(new MachineWriteResult(wipeRequested(), new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(machine);
        IllegalStateException failure = new IllegalStateException("Mongo is down");
        doThrow(failure).when(machineCleanup).cleanUpWipedMachine(TENANT_ID, MACHINE_ID);

        // execution / verifications
        assertThatThrownBy(() -> recorder.recordWiped(TENANT_ID, MACHINE_ID, AT)).isSameAs(failure);
    }

    @Test
    void recordFailed_pendingWipe_failsItAndLeavesTheDeviceData() {
        // setup
        Optional<MachineWriteResult> machine = Optional.of(new MachineWriteResult(wipeRequested(), new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(machine);

        // execution
        boolean recorded = recorder.recordFailed(TENANT_ID, MACHINE_ID, ERROR, AT);

        // verifications
        assertThat(recorded).isTrue();
        verifyNoInteractions(machineCleanup);
        verify(eventRecorder).record(events.capture());
        MdmDeviceEventEntry event = events.getValue();
        assertThat(event.getId()).isEqualTo("wipe-1:WIPE_FAILED");
        assertThat(event.getType()).isEqualTo(MdmDeviceEventType.WIPE_FAILED);
        assertThat(event.getDetail()).isEqualTo(ERROR);
    }

    @Test
    void recordFailed_noMatchingWipe_reportsIt() {
        // setup
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(Optional.empty());

        // execution
        boolean recorded = recorder.recordFailed(TENANT_ID, MACHINE_ID, ERROR, AT);

        // verifications
        assertThat(recorded).isFalse();
        verifyNoInteractions(eventRecorder);
    }

    @Test
    void recordRequested_wipeStored_recordsThatItWasSentByTheTechnician() {
        // setup
        Machine requested = wipeRequested();
        DeviceWipe wipe = requested.getWipe();
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class)))
                .thenReturn(Optional.of(new MachineWriteResult(new Machine(), requested)));

        // execution
        recorder.recordRequested(MACHINE_ID, wipe, AT.minusSeconds(60));

        // verifications
        verify(eventRecorder).record(events.capture());
        MdmDeviceEventEntry event = events.getValue();
        assertThat(event.getId()).isEqualTo("wipe-1:WIPE_SENT");
        assertThat(event.getType()).isEqualTo(MdmDeviceEventType.WIPE_SENT);
        assertThat(event.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(event.getAt()).isEqualTo(wipe.getRequestedAt());
        assertThat(event.getByUserId()).isEqualTo("user-1");
        assertThat(event.getDetail()).isNull();
    }

    private static Machine wipeRequested() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setTenantId(TENANT_ID);
        machine.setWipe(DeviceWipe.builder()
                .requestId("wipe-1")
                .state(DeviceWipeState.WIPE_PENDING)
                .requestedBy("user-1")
                .requestedAt(AT.minusSeconds(30))
                .build());
        return machine;
    }
}
