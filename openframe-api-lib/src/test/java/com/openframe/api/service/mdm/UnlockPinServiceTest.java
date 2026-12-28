package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.UnlockPin;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.mdm.MdmDeviceEventRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.model.HostUnlockPin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UnlockPinServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final long HOST_ID = 42L;
    private static final String PIN = "012345";
    private static final String USER_ID = "user-1";
    private static final String TENANT_ID = "tenant-1";

    @Mock private DeviceService deviceService;
    @Mock private FleetHostIdResolver fleetHostIdResolver;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private MdmDeviceEventRecorder mdmDeviceEventRecorder;

    @Captor private ArgumentCaptor<MdmDeviceEventEntry> viewed;

    @InjectMocks
    private UnlockPinService service;

    @Test
    void revealUnlockPin_lockedMac_returnsThePinHiddenFromToString() {
        // setup
        givenMacOnHost();
        when(fleet.getHostUnlockPin(HOST_ID)).thenReturn(new HostUnlockPin(HOST_ID, PIN));

        // execution
        UnlockPin unlockPin = service.revealUnlockPin(MACHINE_ID, USER_ID);

        // verifications
        assertThat(unlockPin.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(unlockPin.getPin()).isEqualTo(PIN);
        assertThat(unlockPin.toString()).doesNotContain(PIN);
    }

    @Test
    void revealUnlockPin_lockedMac_recordsWhoViewedItWithoutThePin() {
        // setup
        givenMacOnHost();
        when(fleet.getHostUnlockPin(HOST_ID)).thenReturn(new HostUnlockPin(HOST_ID, PIN));
        Instant before = Instant.now();

        // execution
        service.revealUnlockPin(MACHINE_ID, USER_ID);

        // verifications
        verify(mdmDeviceEventRecorder).record(viewed.capture());
        MdmDeviceEventEntry event = viewed.getValue();
        assertThat(event.getId()).isNotBlank();
        assertThat(event.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(event.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(event.getType()).isEqualTo(MdmDeviceEventType.UNLOCK_PIN_VIEWED);
        assertThat(event.getAt()).isBetween(before, Instant.now());
        assertThat(event.getByUserId()).isEqualTo(USER_ID);
        assertThat(event.getDetail()).isNull();
    }

    @Test
    void revealUnlockPin_isAuditedAsAPinView() throws Exception {
        // execution
        Audited audited = UnlockPinService.class.getMethod("revealUnlockPin", String.class, String.class)
                .getAnnotation(Audited.class);

        // verifications
        assertThat(audited.action()).isEqualTo(AuditAction.DEVICE_UNLOCK_PIN_VIEW);
        assertThat(audited.targetId()).isEqualTo("#machineId");
    }

    @Test
    void revealUnlockPin_windowsPc_refusedWithoutCallingFleet() {
        // setup
        Machine windows = mac();
        windows.setOsType(OsType.WINDOWS);
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(windows);

        // execution / verifications
        assertThatThrownBy(() -> service.revealUnlockPin(MACHINE_ID, USER_ID)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetHostIdResolver, fleetMdmClientProvider, mdmDeviceEventRecorder);
    }

    @Test
    void revealUnlockPin_wipedMac_refusedWithoutCallingFleet() {
        // setup
        Machine wiped = mac();
        wiped.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(wiped);

        // execution / verifications
        assertThatThrownBy(() -> service.revealUnlockPin(MACHINE_ID, USER_ID)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetHostIdResolver, fleetMdmClientProvider, mdmDeviceEventRecorder);
    }

    @Test
    void revealUnlockPin_macNotLocked_rethrowsFleetsRefusalAndRecordsNoView() {
        // setup
        givenMacOnHost();
        FleetMdmApiException refusal = new FleetMdmApiException("refused", 422, "", "Host is not locked.");
        when(fleet.getHostUnlockPin(HOST_ID)).thenThrow(refusal);

        // execution / verifications
        assertThatThrownBy(() -> service.revealUnlockPin(MACHINE_ID, USER_ID)).isSameAs(refusal);
        verifyNoInteractions(mdmDeviceEventRecorder);
    }

    private void givenMacOnHost() {
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(mac());
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenReturn(HOST_ID);
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
    }

    private static Machine mac() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setTenantId(TENANT_ID);
        machine.setOsType(OsType.MAC_OS);
        return machine;
    }
}
