package com.openframe.api.service.mdm;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.mdm.DeviceLockRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceLockServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final long HOST_ID = 42L;
    private static final String USER_ID = "user-1";
    private static final String MESSAGE = "Call IT on +1 555 0142";

    @Mock private DeviceService deviceService;
    @Mock private FleetHostIdResolver fleetHostIdResolver;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private DeviceLockRecorder deviceLockRecorder;
    @Mock private LockScreenMessageService lockScreenMessageService;

    @Captor private ArgumentCaptor<DeviceLock> written;
    @Captor private ArgumentCaptor<Instant> inFlightSince;

    @Captor private ArgumentCaptor<MachineWriteResult> takenBack;

    private DeviceLockService service;

    private Machine stored;

    @BeforeEach
    void setUp() {
        FleetDeviceRequests fleetDeviceRequests = new FleetDeviceRequests(deviceService, fleetHostIdResolver, fleetMdmClientProvider);
        service = new DeviceLockService(fleetDeviceRequests, deviceLockRecorder, lockScreenMessageService);
    }

    @Test
    void lockWindowsDevice_managedWindowsDevice_recordsThePendingLockThenAsksFleet() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        Machine result = service.lockWindowsDevice(MACHINE_ID, USER_ID);

        // verifications
        InOrder order = inOrder(deviceLockRecorder, fleet);
        order.verify(deviceLockRecorder).recordRequested(eq(MACHINE_ID), written.capture(), inFlightSince.capture());
        order.verify(fleet).lockHost(HOST_ID, MESSAGE);
        order.verifyNoMoreInteractions();
        DeviceLock lock = written.getValue();
        assertThat(result.getLock()).isEqualTo(lock);
        assertThat(lock.getState()).isEqualTo(DeviceLockState.LOCK_PENDING);
        assertThat(lock.getMessage()).isEqualTo(MESSAGE);
        assertThat(lock.getRequestedBy()).isEqualTo(USER_ID);
        assertThat(lock.getRequestedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        assertThat(lock.getRequestId()).isNotBlank();
        assertThat(lock.getLockedAt()).isNull();
        assertThat(inFlightSince.getValue()).isEqualTo(lock.getRequestedAt().minus(Duration.ofMinutes(1)));
    }

    @Test
    void lockWindowsDevice_unknownDevice_throwsNotFound() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID))
                .isInstanceOf(DeviceNotFoundException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockWindowsDevice_macDevice_refusedWithoutCallingFleet() {
        // setup
        Machine mac = windowsMachine(DeviceStatus.MANAGED);
        mac.setOsType(OsType.MAC_OS);
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(mac));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "PENDING_DELETION", "DELETED", "ARCHIVED", "WIPED"})
    void lockWindowsDevice_deviceNotManaged_refusedWithoutCallingFleet(DeviceStatus status) {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(status)));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockWindowsDevice_bitLockerReportedOff_refusedWithoutCallingFleet() {
        // setup
        Machine machine = windowsMachine(DeviceStatus.MANAGED);
        machine.setDiskEncryption(DeviceDiskEncryption.builder().recoveryKeyStored(true).bitLockerOn(false).build());
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("BitLocker isn't protecting its system drive");
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockWindowsDevice_deviceWithoutFleetHost_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)));
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenThrow(new BadRequestException("The device is not connected to Fleet"));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockWindowsDevice_fleetNotConfigured_nothingWritten() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenThrow(new IllegalStateException("Fleet MDM tool not configured"));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(deviceLockRecorder);
    }

    @Test
    void lockWindowsDevice_lockStillInFlightOrDeviceChanged_conflictWithoutCallingFleet() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(deviceLockRecorder.recordRequested(eq(MACHINE_ID), any(DeviceLock.class), any(Instant.class)))
                .thenThrow(new ConflictException("in flight"));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(fleet);
    }

    @Test
    void lockWindowsDevice_refusedByFleet_takesBackTheLockAndRethrows() {
        // setup
        Machine machine = windowsMachine(DeviceStatus.MANAGED);
        DeviceLock previous = DeviceLock.builder().requestId("lock-0").state(DeviceLockState.LOCKED).build();
        machine.setLock(previous);
        givenDeviceOnHost(machine);
        givenFleet();
        FleetMdmApiException refusal = new FleetMdmApiException("lock refused", 422, "{}", "Lock needs BitLocker.");
        doThrow(refusal).when(fleet).lockHost(HOST_ID, MESSAGE);

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID)).isSameAs(refusal);
        verify(deviceLockRecorder).recordRequested(eq(MACHINE_ID), written.capture(), any(Instant.class));
        verify(deviceLockRecorder).takeBack(takenBack.capture());
        MachineWriteResult refused = takenBack.getValue();
        assertThat(refused.after().getLock()).isEqualTo(written.getValue());
        assertThat(refused.before().getLock()).isEqualTo(previous);
    }

    @Test
    void lockWindowsDevice_takeBackFails_keepsTheRefusalWithTheFailureSuppressed() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();
        FleetMdmApiException refusal = new FleetMdmApiException("lock refused", 422, "{}", "Lock needs BitLocker.");
        doThrow(refusal).when(fleet).lockHost(HOST_ID, MESSAGE);
        DataAccessResourceFailureException mongoDown = new DataAccessResourceFailureException("mongo down");
        doThrow(mongoDown).when(deviceLockRecorder).takeBack(any(MachineWriteResult.class));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID))
                .isSameAs(refusal)
                .hasSuppressedException(mongoDown);
    }

    @Test
    void lockWindowsDevice_fleetUnreachable_keepsTheLockItMayHaveQueued() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();
        FleetMdmException timeout = new FleetMdmException("Failed to lock Fleet host 42");
        doThrow(timeout).when(fleet).lockHost(HOST_ID, MESSAGE);

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID)).isSameAs(timeout);
        verify(deviceLockRecorder, never()).takeBack(any());
    }

    @Test
    void lockWindowsDevice_fleetServerError_keepsTheLockItMayHaveQueued() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();
        FleetMdmApiException serverError = new FleetMdmApiException("lock failed", 502, "", null);
        doThrow(serverError).when(fleet).lockHost(HOST_ID, MESSAGE);

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, USER_ID)).isSameAs(serverError);
        verify(deviceLockRecorder, never()).takeBack(any());
    }

    @Test
    void lockMacDevice_managedMac_sendsTheMessageAndRecordsThePendingLock() {
        // setup
        Machine mac = macMachine(DeviceStatus.MANAGED);
        givenDeviceOnHost(mac);
        givenFleet();

        // execution
        Machine result = service.lockMacDevice(MACHINE_ID, USER_ID);

        // verifications
        InOrder order = inOrder(deviceLockRecorder, fleet);
        order.verify(deviceLockRecorder).recordRequested(eq(MACHINE_ID), written.capture(), any(Instant.class));
        order.verify(fleet).lockHost(HOST_ID, MESSAGE);
        order.verifyNoMoreInteractions();
        DeviceLock lock = written.getValue();
        assertThat(result.getLock()).isEqualTo(lock);
        assertThat(lock.getState()).isEqualTo(DeviceLockState.LOCK_PENDING);
        assertThat(lock.getMessage()).isEqualTo(MESSAGE);
        assertThat(lock.getRequestedBy()).isEqualTo(USER_ID);
    }

    @Test
    void lockMacDevice_windowsPc_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)));

        // execution / verifications
        assertThatThrownBy(() -> service.lockMacDevice(MACHINE_ID, USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Only a managed Mac can be locked");
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "PENDING_DELETION", "DELETED", "ARCHIVED", "WIPED"})
    void lockMacDevice_deviceNotManaged_refusedWithoutCallingFleet(DeviceStatus status) {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(macMachine(status)));

        // execution / verifications
        assertThatThrownBy(() -> service.lockMacDevice(MACHINE_ID, USER_ID)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockMacDevice_refusedByFleet_takesBackTheLockAndRethrows() {
        // setup
        givenDeviceOnHost(macMachine(DeviceStatus.MANAGED));
        givenFleet();
        FleetMdmApiException refusal = new FleetMdmApiException("lock refused", 422, "{}", "Host is not enrolled in MDM.");
        doThrow(refusal).when(fleet).lockHost(HOST_ID, MESSAGE);

        // execution / verifications
        assertThatThrownBy(() -> service.lockMacDevice(MACHINE_ID, USER_ID)).isSameAs(refusal);
        verify(deviceLockRecorder).takeBack(any(MachineWriteResult.class));
    }

    private void givenDeviceOnHost(Machine machine) {
        stored = machine;
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenReturn(HOST_ID);
        when(lockScreenMessageService.lockScreenMessageOf(machine)).thenReturn(MESSAGE);
    }

    private void givenFleet() {
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(deviceLockRecorder.recordRequested(eq(MACHINE_ID), any(DeviceLock.class), any(Instant.class)))
                .thenAnswer(invocation -> started(invocation.getArgument(1)));
    }

    private MachineWriteResult started(DeviceLock lock) {
        Machine after = windowsMachine(stored.getStatus());
        after.setLock(lock);
        return new MachineWriteResult(stored, after);
    }

    private static Machine windowsMachine(DeviceStatus status) {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setHostname("NW-LT-011");
        machine.setStatus(status);
        machine.setOsType(OsType.WINDOWS);
        return machine;
    }

    private static Machine macMachine(DeviceStatus status) {
        Machine machine = windowsMachine(status);
        machine.setOsType(OsType.MAC_OS);
        return machine;
    }
}
