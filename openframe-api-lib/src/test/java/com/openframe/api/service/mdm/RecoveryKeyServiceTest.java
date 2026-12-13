package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.RecoveryKey;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
import com.openframe.sdk.fleetmdm.model.HostEncryptionKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecoveryKeyServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final long HOST_ID = 42L;
    private static final String KEY = "123456-234567-345678-456789-567890-678901-789012-890123";
    private static final Instant STORED_AT = Instant.parse("2026-10-14T10:20:00Z");
    private static final String KEY_ID = "{3F2A9C1D-7B44-4E1A-9D0C-2B8E61F05A77}";

    @Mock private DeviceService deviceService;
    @Mock private FleetHostIdResolver fleetHostIdResolver;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;

    @InjectMocks
    private RecoveryKeyService service;

    @Test
    void revealRecoveryKey_keyInFleet_returnsItWithWhenItWasStored() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(KEY);

        // execution
        RecoveryKey key = service.revealRecoveryKey(MACHINE_ID);

        // verifications
        assertThat(key.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(key.getKey()).isEqualTo(KEY);
        assertThat(key.getStoredAt()).isEqualTo(STORED_AT);
        assertThat(key.toString()).doesNotContain(KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "123456234567345678456789567890678901789012890123",
            "123456 234567 345678 456789 567890 678901 789012 890123",
            " 123456-234567-345678-456789-567890-678901-789012-890123\n"})
    void revealRecoveryKey_keyInAnotherLayout_returnsItInEightGroupsOfSix(String stored) {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(stored);

        // execution / verifications
        assertThat(service.revealRecoveryKey(MACHINE_ID).getKey()).isEqualTo(KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345-234567", "ABCDEF-234567-345678-456789-567890-678901-789012-890123",
            "1234567-234567-345678-456789-567890-678901-789012-89012"})
    void revealRecoveryKey_keyThatIsNoRecoveryPassword_failsWithoutTheKeyInTheMessage(String stored) {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(stored);

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID))
                .isInstanceOf(IllegalStateException.class)
                .message().doesNotContain(stored);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"MANAGED", "OFFLINE", "WIPED", "ARCHIVED"})
    void revealRecoveryKey_windowsDeviceInAnyState_returnsTheKey(DeviceStatus status) {
        // setup
        givenDeviceOnHost(windowsMachine(status));
        givenFleetKey(KEY);

        // execution / verifications
        assertThat(service.revealRecoveryKey(MACHINE_ID).getKey()).isEqualTo(KEY);
    }

    @Test
    void revealRecoveryKey_keyWithItsKeyId_returnsTheKeyIdAndTheSystemDrive() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleetKey(KEY, KEY_ID);

        // execution
        RecoveryKey revealed = service.revealRecoveryKey(MACHINE_ID);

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
        RecoveryKey revealed = service.revealRecoveryKey(MACHINE_ID);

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
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("OpenFrame holds no BitLocker recovery key for this device");
    }

    @Test
    void revealRecoveryKey_fleetRefuses_passesTheRefusalOn() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        FleetMdmApiException refusal = new FleetMdmApiException("read refused", 400, "{}", "Windows MDM isn't turned on.");
        when(fleet.getHostEncryptionKey(HOST_ID)).thenThrow(refusal);

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID)).isSameAs(refusal);
    }

    @Test
    void revealRecoveryKey_unknownDevice_throwsNotFound() {
        // setup
        when(deviceService.getByMachineId(MACHINE_ID))
                .thenThrow(new DeviceNotFoundException("Device not found: " + MACHINE_ID));

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID)).isInstanceOf(DeviceNotFoundException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void revealRecoveryKey_macDevice_refusedWithoutCallingFleet() {
        // setup
        Machine mac = windowsMachine(DeviceStatus.MANAGED);
        mac.setOsType(OsType.MAC_OS);
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(mac);

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void revealRecoveryKey_deviceWithoutFleetHost_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.getByMachineId(MACHINE_ID)).thenReturn(windowsMachine(DeviceStatus.MANAGED));
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenThrow(new BadRequestException("The device is not connected to Fleet"));

        // execution / verifications
        assertThatThrownBy(() -> service.revealRecoveryKey(MACHINE_ID)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void revealRecoveryKey_auditsEveryDisclosureWithoutCoalescing() throws NoSuchMethodException {
        Audited audited = RecoveryKeyService.class.getMethod("revealRecoveryKey", String.class)
                .getAnnotation(Audited.class);

        assertThat(audited.everyRead()).isTrue();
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
        machine.setStatus(status);
        machine.setOsType(OsType.WINDOWS);
        return machine;
    }
}
