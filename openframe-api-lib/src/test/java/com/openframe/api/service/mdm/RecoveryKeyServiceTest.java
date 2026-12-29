package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.RecoveryKey;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.MdmDeviceEventRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
import com.openframe.sdk.fleetmdm.model.HostEncryptionKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecoveryKeyServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final long HOST_ID = 42L;
    private static final String KEY = "123456-234567-345678-456789-567890-678901-789012-890123";
    private static final String FILE_VAULT_KEY = "5ADZ-HTZ8-LJJ4-B2F8-JWH3-YPBT";
    private static final Instant STORED_AT = Instant.parse("2026-10-14T10:20:00Z");
    private static final String KEY_ID = "{3F2A9C1D-7B44-4E1A-9D0C-2B8E61F05A77}";
    private static final String USER_ID = "user-1";
    private static final String TENANT_ID = "tenant-1";

    @Mock private DeviceService deviceService;
    @Mock private FleetHostIdResolver fleetHostIdResolver;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private MachineWriter machineWriter;
    @Mock private MdmDeviceEventRecorder mdmDeviceEventRecorder;

    @Captor private ArgumentCaptor<MachineUpdate> lastViewed;
    @Captor private ArgumentCaptor<Machine> viewed;

    @InjectMocks
    private RecoveryKeyService service;

    @Test
    void revealRecoveryKey_keyInFleet_returnsItWithWhenItWasStored() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(KEY);

        // execution
        RecoveryKey key = service.revealRecoveryKey(MACHINE_ID, USER_ID);

        // verifications
        assertThat(key.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(key.getKey()).isEqualTo(KEY);
        assertThat(key.getStoredAt()).isEqualTo(STORED_AT);
        assertThat(key.toString()).doesNotContain(KEY);
    }

    @Test
    void revealRecoveryKey_keyInFleet_recordsWhoViewedItAndWhen() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(KEY);
        Instant before = Instant.now();

        // execution
        service.revealRecoveryKey(MACHINE_ID, USER_ID);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), lastViewed.capture());
        Machine written = new Machine();
        lastViewed.getValue().applyTo(written);
        Instant viewedAt = written.getDiskEncryption().getRecoveryKeyLastViewedAt();
        assertThat(viewedAt).isBetween(before, Instant.now());
        assertThat(written.getDiskEncryption().getRecoveryKeyLastViewedBy()).isEqualTo(USER_ID);
        verify(mdmDeviceEventRecorder).recordView(viewed.capture(), eq(MdmDeviceEventType.RECOVERY_KEY_VIEWED), eq(USER_ID),
                eq(viewedAt));
        assertThat(viewed.getValue().getMachineId()).isEqualTo(MACHINE_ID);
    }

    @Test
    void revealRecoveryKey_wipedDevice_refusedWithoutCallingFleet() {
        // setup
        Machine wiped = windowsMachine(DeviceStatus.WIPED);
        wiped.setWipe(DeviceWipe.builder().requestId("wipe-1").state(DeviceWipeState.WIPED).build());
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(wiped);

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetHostIdResolver, fleetMdmClientProvider, machineWriter, mdmDeviceEventRecorder);
    }

    @Test
    void revealRecoveryKey_noKeyInFleet_recordsNoView() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(fleet.getHostEncryptionKey(HOST_ID))
                .thenThrow(new FleetMdmNotFoundException("No disk encryption key for Fleet host 42", "{}"));

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID, USER_ID)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(machineWriter, mdmDeviceEventRecorder);
    }

    @Test
    void revealRecoveryKey_keyThatIsNoRecoveryPassword_failsWithoutTheKeyInTheMessage() {
        // setup
        String stored = "ABCDEF-234567-345678-456789-567890-678901-789012-890123";
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(stored);

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID, USER_ID))
                .isInstanceOf(IllegalStateException.class)
                .message().doesNotContain(stored);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"MANAGED", "OFFLINE", "ARCHIVED"})
    void revealRecoveryKey_windowsDeviceInAnyState_returnsTheKey(DeviceStatus status) {
        // setup
        givenDeviceOnHost(windowsMachine(status));
        givenFleetKey(KEY);

        // execution / verifications
        assertThat(service.revealRecoveryKey(MACHINE_ID, USER_ID).getKey()).isEqualTo(KEY);
    }

    @Test
    void revealRecoveryKey_keyWithItsKeyId_returnsTheKeyIdAndTheSystemDrive() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(KEY, KEY_ID);

        // execution
        RecoveryKey revealed = service.revealRecoveryKey(MACHINE_ID, USER_ID);

        // verifications
        assertThat(revealed.getKeyProtectorId()).isEqualTo(KEY_ID);
        assertThat(revealed.getDrive()).isEqualTo("C:");
        assertThat(revealed.getStoredAt()).isEqualTo(STORED_AT);
    }

    @Test
    void revealRecoveryKey_keyFleetHoldsWithoutKeyId_returnsTheKeyWithoutIt() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(KEY);

        // execution
        RecoveryKey revealed = service.revealRecoveryKey(MACHINE_ID, USER_ID);

        // verifications
        assertThat(revealed.getKey()).isEqualTo(KEY);
        assertThat(revealed.getKeyProtectorId()).isNull();
        assertThat(revealed.getDrive()).isEqualTo("C:");
    }

    @Test
    void revealRecoveryKey_noKeyInFleet_throwsNotFound() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(fleet.getHostEncryptionKey(HOST_ID))
                .thenThrow(new FleetMdmNotFoundException("No disk encryption key for Fleet host 42", "{}"));

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID, USER_ID))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("OpenFrame holds no recovery key for this device");
    }

    @Test
    void revealRecoveryKey_fleetRefuses_passesTheRefusalOn() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        FleetMdmApiException refusal = new FleetMdmApiException("read refused", 400, "{}", "Windows MDM isn't turned on.");
        when(fleet.getHostEncryptionKey(HOST_ID)).thenThrow(refusal);

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID, USER_ID)).isSameAs(refusal);
    }

    @Test
    void revealRecoveryKey_unknownDevice_throwsNotFound() {
        // setup
        when(deviceService.getByMachineId(MACHINE_ID))
                .thenThrow(new DeviceNotFoundException("Device not found: " + MACHINE_ID));

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID, USER_ID)).isInstanceOf(DeviceNotFoundException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void revealRecoveryKey_mac_returnsItsFileVaultKeyAsStored() {
        // setup
        Machine mac = windowsMachine(DeviceStatus.MANAGED);
        mac.setOsType(OsType.MAC_OS);
        givenDeviceOnHost(mac);
        givenFleetKey(FILE_VAULT_KEY + "\n");

        // execution
        RecoveryKey revealed = service.revealRecoveryKey(MACHINE_ID, USER_ID);

        // verifications
        assertThat(revealed.getKey()).isEqualTo(FILE_VAULT_KEY);
        assertThat(revealed.getDrive()).isEqualTo("/");
        assertThat(revealed.getKeyProtectorId()).isNull();
        assertThat(revealed.getStoredAt()).isEqualTo(STORED_AT);
        verify(mdmDeviceEventRecorder).recordView(eq(mac), eq(MdmDeviceEventType.RECOVERY_KEY_VIEWED), eq(USER_ID), any());
    }

    @Test
    void revealRecoveryKey_deviceOfUnknownOs_refusedWithoutCallingFleet() {
        // setup
        Machine unknownOs = windowsMachine(DeviceStatus.MANAGED);
        unknownOs.setOsType(null);
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(unknownOs);

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID, USER_ID)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void revealRecoveryKey_deviceWithoutFleetHost_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(windowsMachine(DeviceStatus.MANAGED));
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenThrow(new BadRequestException("The device is not connected to Fleet"));

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID, USER_ID)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    private void givenDeviceOnHost(Machine machine) {
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(machine);
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenReturn(HOST_ID);
    }

    private void givenFleetKey(String key) {
        givenFleetKey(key, null);
    }

    private void givenFleetKey(String key, String keyProtectorId) {
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(fleet.getHostEncryptionKey(HOST_ID)).thenReturn(new HostEncryptionKey(key, STORED_AT, keyProtectorId));
    }

    private static Machine windowsMachine(DeviceStatus status) {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setTenantId(TENANT_ID);
        machine.setStatus(status);
        machine.setOsType(OsType.WINDOWS);
        return machine;
    }
}
