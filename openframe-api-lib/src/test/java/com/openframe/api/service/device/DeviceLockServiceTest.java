package com.openframe.api.service.device;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.rmm.DeviceLockRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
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
import static org.mockito.ArgumentMatchers.anyString;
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
    private static final String MESSAGE = "This laptop belongs to Northwind Logistics. Call +1 555 0142.";

    @Mock private DeviceService deviceService;
    @Mock private FleetHostIdResolver fleetHostIdResolver;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private DeviceLockRecorder deviceLockRecorder;

    @Captor private ArgumentCaptor<DeviceLock> written;
    @Captor private ArgumentCaptor<Instant> inFlightSince;

    @InjectMocks
    private DeviceLockService service;

    private Machine stored;

    @Test
    void lockWindowsDevice_managedWindowsDevice_recordsThePendingLockThenAsksFleet() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        Machine result = service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID);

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
    void lockWindowsDevice_messageWithSurroundingSpaces_sendsItStripped() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        service.lockWindowsDevice(MACHINE_ID, "  " + MESSAGE + " ", USER_ID);

        // verifications
        verify(fleet).lockHost(HOST_ID, MESSAGE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void lockWindowsDevice_blankMessage_locksWithoutOne(String message) {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        Machine result = service.lockWindowsDevice(MACHINE_ID, message, USER_ID);

        // verifications
        verify(fleet).lockHost(eq(HOST_ID), isNull());
        assertThat(result.getLock().getMessage()).isNull();
    }

    @Test
    void lockWindowsDevice_messageOfTheLongestLength_accepted() {
        // setup
        String longest = "x".repeat(DeviceLockService.MAX_MESSAGE_LENGTH);
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        service.lockWindowsDevice(MACHINE_ID, longest, USER_ID);

        // verifications
        verify(fleet).lockHost(HOST_ID, longest);
    }

    @Test
    void lockWindowsDevice_messageTooLong_refusedWithoutWritingOrCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)));
        String tooLong = "x".repeat(DeviceLockService.MAX_MESSAGE_LENGTH + 1);

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, tooLong, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockWindowsDevice_messageOnTwoLines_keepsTheLineBreak() {
        // setup
        String twoLines = "This laptop belongs to Northwind Logistics.\nIf you found it, please call +1 555 0142.";
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        Machine result = service.lockWindowsDevice(MACHINE_ID, twoLines, USER_ID);

        // verifications
        verify(fleet).lockHost(HOST_ID, twoLines);
        assertThat(result.getLock().getMessage()).isEqualTo(twoLines);
    }

    @Test
    void lockWindowsDevice_windowsLineBreak_sentAsOne() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        service.lockWindowsDevice(MACHINE_ID, "Northwind Logistics\r\nCall +1 555 0142\r\n", USER_ID);

        // verifications
        verify(fleet).lockHost(HOST_ID, "Northwind Logistics\nCall +1 555 0142");
    }

    @Test
    void lockWindowsDevice_longestMessageWithLineBreaks_eachCountedAsOne() {
        // setup
        String longest = "x\r\n".repeat(DeviceLockService.MAX_MESSAGE_LENGTH / 2 - 1) + "xy";
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        service.lockWindowsDevice(MACHINE_ID, longest, USER_ID);

        // verifications
        verify(fleet).lockHost(HOST_ID, longest.replace("\r\n", "\n"));
    }

    @Test
    void lockWindowsDevice_messageWithCharactersOutsideTheBasicPlane_countedAsCharacters() {
        // setup
        String emoji = "\uD83D\uDD12".repeat(DeviceLockService.MAX_MESSAGE_LENGTH);
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        service.lockWindowsDevice(MACHINE_ID, emoji, USER_ID);

        // verifications
        verify(fleet).lockHost(HOST_ID, emoji);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Call us\tnow", "bell\u0007", "Call us\rnow"})
    void lockWindowsDevice_messageWithControlCharacters_refusedWithoutWritingOrCallingFleet(String message) {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, message, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockWindowsDevice_unknownDevice_throwsNotFound() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID))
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
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "PENDING_DELETION", "DELETED", "ARCHIVED", "WIPED"})
    void lockWindowsDevice_deviceNotManaged_refusedWithoutCallingFleet(DeviceStatus status) {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(status)));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockWindowsDevice_deviceWithoutFleetHost_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)));
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenThrow(new BadRequestException("The device is not connected to Fleet"));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(deviceLockRecorder, fleetMdmClientProvider);
    }

    @Test
    void lockWindowsDevice_fleetNotConfigured_nothingWritten() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenThrow(new IllegalStateException("Fleet MDM tool not configured"));

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(deviceLockRecorder);
    }

    @Test
    void lockWindowsDevice_lockStillInFlightOrDeviceChanged_conflictWithoutCallingFleet() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(deviceLockRecorder.recordRequested(eq(MACHINE_ID), any(DeviceLock.class), any(Instant.class)))
                .thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID))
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
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID)).isSameAs(refusal);
        verify(deviceLockRecorder).recordRequested(eq(MACHINE_ID), written.capture(), any(Instant.class));
        verify(deviceLockRecorder).takeBack(MACHINE_ID, written.getValue().getRequestId(), previous);
    }

    @Test
    void lockWindowsDevice_takeBackFails_keepsTheRefusalWithTheFailureSuppressed() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();
        FleetMdmApiException refusal = new FleetMdmApiException("lock refused", 422, "{}", "Lock needs BitLocker.");
        doThrow(refusal).when(fleet).lockHost(HOST_ID, MESSAGE);
        DataAccessResourceFailureException mongoDown = new DataAccessResourceFailureException("mongo down");
        doThrow(mongoDown).when(deviceLockRecorder).takeBack(eq(MACHINE_ID), anyString(), isNull());

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID))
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
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID)).isSameAs(timeout);
        verify(deviceLockRecorder, never()).takeBack(anyString(), anyString(), any());
    }

    @Test
    void lockWindowsDevice_fleetServerError_keepsTheLockItMayHaveQueued() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();
        FleetMdmApiException serverError = new FleetMdmApiException("lock failed", 502, "", null);
        doThrow(serverError).when(fleet).lockHost(HOST_ID, MESSAGE);

        // execution / verifications
        assertThatThrownBy(() -> service.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID)).isSameAs(serverError);
        verify(deviceLockRecorder, never()).takeBack(anyString(), anyString(), any());
    }

    private void givenDeviceOnHost(Machine machine) {
        stored = machine;
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenReturn(HOST_ID);
    }

    private void givenFleet() {
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(deviceLockRecorder.recordRequested(eq(MACHINE_ID), any(DeviceLock.class), any(Instant.class)))
                .thenAnswer(invocation -> Optional.of(started(invocation.getArgument(1))));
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
}
