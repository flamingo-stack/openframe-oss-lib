package com.openframe.api.service.device;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.model.WindowsWipeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
class DeviceWipeServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String HOSTNAME = "DESKTOP-7Q2K9";
    private static final long HOST_ID = 42L;
    private static final String USER_ID = "user-1";

    @Mock private DeviceService deviceService;
    @Mock private ToolConnectionRepository toolConnectionRepository;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private MachineRepository machineRepository;

    @Captor private ArgumentCaptor<DeviceWipe> written;
    @Captor private ArgumentCaptor<Instant> inFlightSince;

    @InjectMocks
    private DeviceWipeService service;

    private Machine stored;

    @Test
    void wipeWindowsDevice_confirmedManagedWindowsDevice_requestsProtectedWipe() {
        // setup
        Machine machine = windowsMachine(DeviceStatus.MANAGED);
        givenDeviceOnHost(machine);
        givenFleet();

        // execution
        Machine result = service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID);

        // verifications
        InOrder order = inOrder(machineRepository, fleet);
        order.verify(machineRepository).startWipe(eq(MACHINE_ID), written.capture(), any(Instant.class));
        order.verify(fleet).wipeHost(HOST_ID, WindowsWipeType.DO_WIPE_PROTECTED);
        order.verifyNoMoreInteractions();
        assertThat(result.getWipe()).isEqualTo(written.getValue());
        assertThat(result.getUpdatedAt()).isEqualTo(written.getValue().getRequestedAt());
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
        when(toolConnectionRepository.findByMachineIdAndToolType(MACHINE_ID, ToolType.FLEET_MDM))
                .thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void wipeWindowsDevice_nonNumericFleetAgentId_refusedWithoutCallingFleet() {
        // setup
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(windowsMachine(DeviceStatus.MANAGED)));
        when(toolConnectionRepository.findByMachineIdAndToolType(MACHINE_ID, ToolType.FLEET_MDM))
                .thenReturn(Optional.of(connection("4C4C4544-0044-3510-8052-B4C04F4B4E33")));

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
        verifyNoInteractions(machineRepository);
    }

    @Test
    void wipeWindowsDevice_anotherRequestInFlight_conflictWithoutCallingFleet() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(machineRepository.startWipe(eq(MACHINE_ID), any(DeviceWipe.class), any(Instant.class))).thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(fleet);
        verify(machineRepository, never()).takeBackWipe(any(), any(), any());
    }

    @Test
    void wipeWindowsDevice_confirmed_requestOfTheLastMinuteCountsAsInFlight() {
        // setup
        givenDeviceOnHost(windowsMachine(DeviceStatus.MANAGED));
        givenFleet();

        // execution
        service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID);

        // verifications
        verify(machineRepository).startWipe(eq(MACHINE_ID), written.capture(), inFlightSince.capture());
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
        verify(machineRepository).startWipe(eq(MACHINE_ID), written.capture(), any(Instant.class));
        String requestId = written.getValue().getRequestId();
        assertThat(requestId).isNotEqualTo("earlier");
        verify(machineRepository).takeBackWipe(MACHINE_ID, requestId, previous);
    }

    @Test
    void wipeWindowsDevice_firstWipeRefused_leavesNoWipe() {
        // setup
        givenFleetAnswersWipe(windowsMachine(DeviceStatus.MANAGED), 422);

        // execution / verifications
        assertThatThrownBy(() -> service.wipeWindowsDevice(MACHINE_ID, HOSTNAME, USER_ID))
                .isInstanceOf(FleetMdmApiException.class);
        verify(machineRepository).takeBackWipe(eq(MACHINE_ID), anyString(), isNull());
    }

    @Test
    void wipeWindowsDevice_refusalCannotBeTakenBack_propagatesTheRefusal() {
        // setup
        FleetMdmApiException failure = givenFleetAnswersWipe(windowsMachine(DeviceStatus.MANAGED), 422);
        IllegalStateException takeBackFailure = new IllegalStateException("Mongo is down");
        doThrow(takeBackFailure).when(machineRepository).takeBackWipe(eq(MACHINE_ID), anyString(), isNull());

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
        verify(machineRepository, never()).takeBackWipe(any(), any(), any());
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
        verify(machineRepository, never()).takeBackWipe(any(), any(), any());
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
        Optional<Machine> before = Optional.of(stored);
        when(machineRepository.startWipe(eq(MACHINE_ID), any(DeviceWipe.class), any(Instant.class))).thenReturn(before);
    }

    private void givenDeviceOnHost(Machine machine) {
        stored = machine;
        when(deviceService.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        when(toolConnectionRepository.findByMachineIdAndToolType(MACHINE_ID, ToolType.FLEET_MDM))
                .thenReturn(Optional.of(connection(String.valueOf(HOST_ID))));
    }

    private static Machine windowsMachine(DeviceStatus status) {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setHostname(HOSTNAME);
        machine.setStatus(status);
        machine.setOsType(OsType.WINDOWS);
        return machine;
    }

    private static ToolConnection connection(String agentToolId) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId(MACHINE_ID);
        connection.setToolType(ToolType.FLEET_MDM);
        connection.setAgentToolId(agentToolId);
        return connection;
    }
}
