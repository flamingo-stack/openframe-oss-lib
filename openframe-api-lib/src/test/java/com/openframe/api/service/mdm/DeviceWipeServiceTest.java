package com.openframe.api.service.mdm;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.mdm.DeviceWipeRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.model.WindowsWipeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
class DeviceWipeServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String HOSTNAME = "DESKTOP-7Q2K9";
    private static final long HOST_ID = 42L;
    private static final String USER_ID = "user-1";

    @Mock private DeviceService deviceService;
    @Mock private FleetHostIdResolver fleetHostIdResolver;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private DeviceWipeRecorder deviceWipeRecorder;

    @Captor private ArgumentCaptor<DeviceWipe> written;
    @Captor private ArgumentCaptor<Instant> inFlightSince;

    @Captor private ArgumentCaptor<MachineWriteResult> takenBack;

    private DeviceWipeService service;

    private Machine stored;

    @BeforeEach
    void setUp() {
        FleetDeviceRequests fleetDeviceRequests = new FleetDeviceRequests(deviceService, fleetHostIdResolver, fleetMdmClientProvider);
        service = new DeviceWipeService(fleetDeviceRequests, deviceWipeRecorder);
    }

    @Test
    void wipeWindowsDevice_confirmedManagedWindowsDevice_requestsProtectedWipe() {
        // setup
        Machine machine = windowsMachine(DeviceStatus.MANAGED);
        givenDeviceOnHost(machine);
        givenFleet();

        // execution
        Machine result = service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID);

        // verifications
        InOrder order = inOrder(deviceWipeRecorder, fleet);
        order.verify(deviceWipeRecorder).recordRequested(eq(MACHINE_ID), written.capture(), any(Instant.class));
        order.verify(fleet).wipeHost(HOST_ID, WindowsWipeType.DO_WIPE_PROTECTED);
        order.verifyNoMoreInteractions();
        assertThat(result.getWipe()).isEqualTo(written.getValue());
        assertThat(result.getWipe().getState()).isEqualTo(DeviceWipeState.WIPE_PENDING);
        assertThat(result.getWipe().getRequestedBy()).isEqualTo(USER_ID);
        assertThat(result.getWipe().getRequestedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        assertThat(result.getWipe().getRequestId()).isNotBlank();
        assertThat(result.getWipe().getWipedAt()).isNull();
        assertThat(result.getWipe().getError()).isNull();
    }

    @Test
    void wipeWindowsDevice_confirmationWithSurroundingSpaces_accepted() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        service.wipeWindowsDevice(MACHINE_ID, "  " + HOSTNAME + " ", USER_ID);

        // verifications
        verify(fleet).wipeHost(HOST_ID, WindowsWipeType.DO_WIPE_PROTECTED);
    }

    @Test
    void wipeWindowsDevice_confirmationMatchesNickname_accepted() {
        // setup
        Machine machine = windowsMachine(DeviceStatus.MANAGED);
        machine.setNickname("Reception PC");
        givenDeviceOnHost(machine);
        givenFleet();

        // execution
        service.wipeWindowsDevice(MACHINE_ID, "Reception PC", USER_ID);

        // verifications
        verify(fleet).wipeHost(HOST_ID, WindowsWipeType.DO_WIPE_PROTECTED);
    }

    @Test
    void wipeWindowsDevice_confirmationOfAnotherName_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)));

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, "desktop-7q2k9", USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The confirmation does not match the device's name");
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void wipeWindowsDevice_unknownDevice_throwsNotFound() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(DeviceNotFoundException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void wipeWindowsDevice_deletedDevice_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.DELETED)));

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Only a managed Windows device can be wiped");
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void wipeWindowsDevice_macDevice_refusedWithoutCallingFleet() {
        // setup
        Machine mac = windowsMachine(DeviceStatus.MANAGED);
        mac.setOsType(OsType.MAC_OS);
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(mac));

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Only a managed Windows device can be wiped");
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void wipeWindowsDevice_deviceWithoutFleetConnection_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)));
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenThrow(new BadRequestException("The device is not connected to Fleet"));

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }


    @Test
    void wipeWindowsDevice_fleetNotConfigured_nothingWritten() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        IllegalStateException failure = new IllegalStateException("Fleet is not configured");
        when(fleetMdmClientProvider.client()).thenThrow(failure);

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID)).isSameAs(failure);
        verifyNoInteractions(deviceWipeRecorder);
    }

    @Test
    void wipeWindowsDevice_anotherRequestInFlight_conflictWithoutCallingFleet() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(deviceWipeRecorder.recordRequested(eq(MACHINE_ID), any(DeviceWipe.class), any(Instant.class))).thenThrow(new ConflictException("in flight"));

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(fleet);
        verify(deviceWipeRecorder, never()).takeBack(any());
    }

    @Test
    void wipeWindowsDevice_confirmed_requestOfTheLastMinuteCountsAsInFlight() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID);

        // verifications
        verify(deviceWipeRecorder).recordRequested(eq(MACHINE_ID), written.capture(), inFlightSince.capture());
        Instant minuteBeforeRequest = written.getValue().getRequestedAt().minus(1, ChronoUnit.MINUTES);
        assertThat(inFlightSince.getValue()).isEqualTo(minuteBeforeRequest);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 402, 404, 409, 422, 499})
    void wipeWindowsDevice_fleetRefuses_takesTheRequestBackAndPropagates(int status) {
        // setup
        Machine machine = windowsMachine(DeviceStatus.MANAGED);
        DeviceWipe previous = DeviceWipe.builder().requestId("earlier").state(DeviceWipeState.FAILED).error("refused").build();
        machine.setWipe(previous);
        FleetMdmApiException failure = givenFleetAnswersWipe(machine, status);

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID)).isSameAs(failure);
        verify(deviceWipeRecorder).recordRequested(eq(MACHINE_ID), written.capture(), any(Instant.class));
        String requestId = written.getValue().getRequestId();
        assertThat(requestId).isNotEqualTo("earlier");
        verify(deviceWipeRecorder).takeBack(takenBack.capture());
        MachineWriteResult refused = takenBack.getValue();
        assertThat(refused.after().getWipe()).isEqualTo(written.getValue());
        assertThat(refused.before().getWipe()).isEqualTo(previous);
    }

    @Test
    void wipeWindowsDevice_firstWipeRefused_leavesNoWipe() {
        // setup
        givenFleetAnswersWipe(windowsMachine(DeviceStatus.MANAGED), 422);

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(FleetMdmApiException.class);
        verify(deviceWipeRecorder).takeBack(takenBack.capture());
        assertThat(takenBack.getValue().before().getWipe()).isNull();
    }

    @Test
    void wipeWindowsDevice_refusalCannotBeTakenBack_propagatesTheRefusal() {
        // setup
        FleetMdmApiException failure = givenFleetAnswersWipe(windowsMachine(DeviceStatus.MANAGED), 422);
        IllegalStateException takeBackFailure = new IllegalStateException("Mongo is down");
        doThrow(takeBackFailure).when(deviceWipeRecorder).takeBack(any(MachineWriteResult.class));

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isSameAs(failure)
                .hasSuppressedException(takeBackFailure);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 599})
    void wipeWindowsDevice_fleetFails_staysPendingAsFleetMayHaveQueuedIt(int status) {
        // setup
        FleetMdmApiException failure = givenFleetAnswersWipe(windowsMachine(DeviceStatus.MANAGED), status);

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID)).isSameAs(failure);
        verify(deviceWipeRecorder, never()).takeBack(any());
    }

    @Test
    void wipeWindowsDevice_fleetUnreachable_staysPendingAsFleetMayHaveQueuedIt() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();
        FleetMdmException failure = new FleetMdmException("Failed to wipe Fleet host 42");
        doThrow(failure).when(fleet).wipeHost(HOST_ID, WindowsWipeType.DO_WIPE_PROTECTED);

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID)).isSameAs(failure);
        verify(deviceWipeRecorder, never()).takeBack(any());
    }

    @Test
    void wipeMacDevice_confirmedManagedMac_recordsThePendingWipeAndAsksFleet() {
        // setup
        givenDeviceOnHost(mac(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        Machine result = service.wipeMacDevice(MACHINE_ID, HOSTNAME, USER_ID);

        // verifications
        InOrder order = inOrder(deviceWipeRecorder, fleet);
        order.verify(deviceWipeRecorder).recordRequested(eq(MACHINE_ID), written.capture(), any(Instant.class));
        order.verify(fleet).wipeMacHost(HOST_ID);
        order.verifyNoMoreInteractions();
        assertThat(result.getWipe()).isEqualTo(written.getValue());
        assertThat(result.getWipe().getState()).isEqualTo(DeviceWipeState.WIPE_PENDING);
        assertThat(result.getWipe().getRequestedBy()).isEqualTo(USER_ID);
    }

    @Test
    void wipeMacDevice_confirmationOfAnotherName_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(mac(DeviceStatus.MANAGED)));

        // execution / verifications
        assertThatThrownBy(() -> service.wipeMacDevice(MACHINE_ID, "another-mac", USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The confirmation does not match the device's name");
        verifyNoInteractions(fleetMdmClientProvider, deviceWipeRecorder);
    }

    @Test
    void wipeMacDevice_windowsPcOrDeletedMac_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)),
                Optional.of(mac(DeviceStatus.DELETED)));

        // execution / verifications
        for (int device = 0; device < 2; device++) {
            assertThatThrownBy(() -> service.wipeMacDevice(MACHINE_ID, HOSTNAME, USER_ID))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessage("Only a managed Mac can be wiped");
        }
        verifyNoInteractions(fleetMdmClientProvider, deviceWipeRecorder);
    }

    @Test
    void wipeMacDevice_refusedByFleet_takesBackTheWipeAndRethrows() {
        // setup
        givenDeviceOnHost(mac(DeviceStatus.MANAGED));
        givenFleet();
        FleetMdmApiException refusal = new FleetMdmApiException("refused", 422, "{}");
        doThrow(refusal).when(fleet).wipeMacHost(HOST_ID);

        // execution / verifications
        assertThatThrownBy(() -> service.wipeMacDevice(MACHINE_ID, HOSTNAME, USER_ID)).isSameAs(refusal);
        verify(deviceWipeRecorder).takeBack(any(MachineWriteResult.class));
    }

    @Test
    void wipeMacDevice_isAuditedAsAWipe() throws Exception {
        // setup
        Audited audited = DeviceWipeService.class.getMethod("wipeMacDevice", String.class, String.class, String.class)
                .getAnnotation(Audited.class);

        // execution / verifications
        assertThat(audited.action()).isEqualTo(AuditAction.DEVICE_WIPE);
        assertThat(audited.targetId()).isEqualTo("#machineId");
    }

    private FleetMdmApiException givenFleetAnswersWipe(Machine machine, int status) {
        givenDeviceOnHost(machine);
        givenFleet();
        FleetMdmApiException failure = new FleetMdmApiException("refused", status, "{}");
        doThrow(failure).when(fleet).wipeHost(HOST_ID, WindowsWipeType.DO_WIPE_PROTECTED);
        return failure;
    }

    private void givenFleet() {
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(deviceWipeRecorder.recordRequested(eq(MACHINE_ID), any(DeviceWipe.class), any(Instant.class)))
                .thenAnswer(invocation -> started(invocation.getArgument(1)));
    }

    private MachineWriteResult started(DeviceWipe wipe) {
        Machine after = windowsMachine(stored.getStatus());
        after.setWipe(wipe);
        return new MachineWriteResult(stored, after);
    }

    private void givenDeviceOnHost(Machine machine) {
        stored = machine;
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        when(fleetHostIdResolver.resolve(MACHINE_ID)).thenReturn(HOST_ID);
    }

    private static Machine mac(DeviceStatus status) {
        Machine machine = windowsMachine(status);
        machine.setOsType(OsType.MAC_OS);
        return machine;
    }

    private static Machine windowsMachine(DeviceStatus status) {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setHostname(HOSTNAME);
        machine.setStatus(status);
        machine.setOsType(OsType.WINDOWS);
        return machine;
    }
}
