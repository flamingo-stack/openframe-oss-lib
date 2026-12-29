package com.openframe.api.service;

import com.openframe.api.dto.force.request.ForceClientUninstallRequest;
import com.openframe.api.dto.force.response.ForceAgentStatus;
import com.openframe.api.dto.force.response.ForceClientUninstallResponse;
import com.openframe.api.dto.force.response.ForceClientUninstallResponseItem;
import com.openframe.api.service.device.DeviceService;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.nats.delivery.ClientUninstallDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ForceClientUninstallServiceTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String OTHER_MACHINE_ID = "mach-77";

    @Mock private MachineRepository machineRepository;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private MachineWriter machineWriter;
    @Mock private DeviceService deviceService;
    @Mock private ToolConnectionService toolConnectionService;
    @Mock private InstalledAgentService installedAgentService;
    @Mock private ApiServiceAudit apiServiceAudit;
    @Captor private ArgumentCaptor<MachineUpdate> updateCaptor;
    @Captor private ArgumentCaptor<ClientUninstallDeliverySeed> seedCaptor;
    @Captor private ArgumentCaptor<Runnable> workCaptor;
    private ForceClientUninstallService service;

    private Machine machine;
    private ForceClientUninstallRequest request;

    @BeforeEach
    void setUp() {
        service = new ForceClientUninstallService(new MachineScopeGuard(mock(MachineRepository.class)), machineRepository, machineWriter, deliveryRouter, deviceService,
                toolConnectionService, installedAgentService, apiServiceAudit);
        machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setStatus(DeviceStatus.ONLINE);
        request = new ForceClientUninstallRequest();
        request.setMachineIds(List.of(MACHINE_ID));
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
    }

    @Test
    void process_routeCarriesIt_sentAndMarkedPendingDeletion() {
        // setup
        runsTheUninstall();
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        ForceClientUninstallResponse response = service.process(request);

        // verifications
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getValue().getMachineId()).isEqualTo(MACHINE_ID);
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        assertThat(updateCaptor.getValue().paths()).containsExactly("status");
        updateCaptor.getValue().applyTo(machine);
        assertThat(machine.getStatus()).isEqualTo(DeviceStatus.PENDING_DELETION);
        verify(machineRepository, never()).save(any());
        assertThat(response.getItems().get(0).getStatus()).isEqualTo(ForceAgentStatus.PROCESSED);
    }

    @Test
    void process_noRouteReachesTheMachine_deletedWithoutPendingDeletion() {
        // setup
        runsTheUninstall();
        when(deliveryRouter.dispatch(any())).thenReturn(false);

        // execution
        ForceClientUninstallResponse response = service.process(request);

        // verifications
        verify(deviceService).updateStatusByMachineId(MACHINE_ID, DeviceStatus.DELETED);
        verify(machineWriter, never()).update(anyString(), any(MachineUpdate.class));
        assertThat(response.getItems().get(0).getStatus()).isEqualTo(ForceAgentStatus.PROCESSED);
    }

    @Test
    void process_noRouteReachesTheMachine_toolConnectionsAndInstalledAgentsDisconnected() {
        // setup
        runsTheUninstall();
        when(deliveryRouter.dispatch(any())).thenReturn(false);

        // execution
        service.process(request);

        // verifications
        verify(toolConnectionService).disconnectAll(MACHINE_ID);
        verify(installedAgentService).disconnectAll(MACHINE_ID);
    }

    @Test
    void process_noRouteReachesTheMachineAndDisconnectFails_stillProcessed() {
        // setup
        runsTheUninstall();
        when(deliveryRouter.dispatch(any())).thenReturn(false);
        doThrow(new DataAccessResourceFailureException("mongo down"))
                .when(toolConnectionService).disconnectAll(MACHINE_ID);

        // execution
        ForceClientUninstallResponse response = service.process(request);

        // verifications
        verify(deviceService).updateStatusByMachineId(MACHINE_ID, DeviceStatus.DELETED);
        assertThat(response.getItems().get(0).getStatus()).isEqualTo(ForceAgentStatus.PROCESSED);
    }

    @Test
    void process_routeCarriesIt_notDeletedUntilTheClientReports() {
        // setup
        runsTheUninstall();
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        service.process(request);

        // verifications
        verify(deviceService, never()).updateStatusByMachineId(anyString(), any());
        verify(toolConnectionService, never()).disconnectAll(anyString());
        verify(installedAgentService, never()).disconnectAll(anyString());
    }

    @Test
    void process_noRouteReachesTheMachineAndDeleteConflicts_failed() {
        // setup
        runsTheUninstall();
        when(deliveryRouter.dispatch(any())).thenReturn(false);
        doThrow(new ConflictException("Device mach-42 changed during schedule cleanup. Try again."))
                .when(deviceService).updateStatusByMachineId(MACHINE_ID, DeviceStatus.DELETED);

        // execution
        ForceClientUninstallResponse response = service.process(request);

        // verifications
        verify(toolConnectionService, never()).disconnectAll(anyString());
        verify(installedAgentService, never()).disconnectAll(anyString());
        assertThat(response.getItems().get(0).getStatus()).isEqualTo(ForceAgentStatus.FAILED);
    }

    @Test
    void process_noRouteReachesOneOfTwoMachines_oneDeletedOtherPendingDeletion() {
        // setup
        runsTheUninstall();
        requestTwoMachines();
        when(deliveryRouter.dispatch(any())).thenReturn(false, true);

        // execution
        ForceClientUninstallResponse response = service.process(request);

        // verifications
        verify(deviceService).updateStatusByMachineId(MACHINE_ID, DeviceStatus.DELETED);
        verify(deviceService, never()).updateStatusByMachineId(OTHER_MACHINE_ID, DeviceStatus.DELETED);
        verify(machineWriter).update(eq(OTHER_MACHINE_ID), any(MachineUpdate.class));
        assertThat(response.getItems())
                .extracting(ForceClientUninstallResponseItem::getMachineId, ForceClientUninstallResponseItem::getStatus)
                .containsExactly(tuple(MACHINE_ID, ForceAgentStatus.PROCESSED),
                        tuple(OTHER_MACHINE_ID, ForceAgentStatus.PROCESSED));
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"WIPED", "MANAGED", "PENDING_DELETION"})
    void process_wipedDevice_deletedRightAwayWithoutTheUninstallCommand(DeviceStatus status) {
        // setup
        runsTheUninstall();
        machine.setStatus(status);
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());

        // execution
        ForceClientUninstallResponse response = service.process(request);

        // verifications
        verifyNoInteractions(deliveryRouter, machineWriter);
        verify(deviceService).updateStatusByMachineId(MACHINE_ID, DeviceStatus.DELETED);
        verify(toolConnectionService).disconnectAll(MACHINE_ID);
        verify(installedAgentService).disconnectAll(MACHINE_ID);
        assertThat(response.getItems().get(0).getStatus()).isEqualTo(ForceAgentStatus.PROCESSED);
    }

    @Test
    void process_wipeStillPending_sendsTheUninstallCommand() {
        // setup
        runsTheUninstall();
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPE_PENDING).build());
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        service.process(request);

        // verifications
        verify(deliveryRouter).dispatch(any());
        verify(deviceService, never()).updateStatusByMachineId(anyString(), any());
    }

    @Test
    void process_machineAlreadyDeleted_skipped() {
        // setup
        runsTheUninstall();
        machine.setStatus(DeviceStatus.DELETED);

        // execution
        ForceClientUninstallResponse response = service.process(request);

        // verifications
        verify(deliveryRouter, never()).dispatch(any());
        assertThat(response.getItems().get(0).getStatus()).isEqualTo(ForceAgentStatus.FAILED);
    }

    @Test
    void process_unknownMachine_refusedAsUnknownMachine() {
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        service.process(request);

        verify(apiServiceAudit).requestUninstall(eq(MACHINE_ID), workCaptor.capture());
        assertThatThrownBy(workCaptor.getValue()::run)
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Unknown machine mach-42");
    }

    @Test
    void process_machineAlreadyDeleted_refusedAsAlreadyDeleted() {
        machine.setStatus(DeviceStatus.DELETED);

        service.process(request);

        verify(apiServiceAudit).requestUninstall(eq(MACHINE_ID), workCaptor.capture());
        assertThatThrownBy(workCaptor.getValue()::run)
                .isInstanceOf(ConflictException.class)
                .hasMessage("Machine mach-42 is already deleted");
    }

    @Test
    void process_firstMachineFailsUnexpectedly_onlyThatMachineFailed() {
        runsTheUninstall();
        requestTwoMachines();
        when(machineRepository.findByMachineId(MACHINE_ID))
                .thenThrow(new DataAccessResourceFailureException("Mongo unreachable"));
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        ForceClientUninstallResponse response = service.process(request);

        assertThat(response.getItems())
                .extracting(ForceClientUninstallResponseItem::getMachineId, ForceClientUninstallResponseItem::getStatus)
                .containsExactly(tuple(MACHINE_ID, ForceAgentStatus.FAILED),
                        tuple(OTHER_MACHINE_ID, ForceAgentStatus.PROCESSED));
    }

    private void requestTwoMachines() {
        Machine otherMachine = new Machine();
        otherMachine.setMachineId(OTHER_MACHINE_ID);
        when(machineRepository.findByMachineId(OTHER_MACHINE_ID)).thenReturn(Optional.of(otherMachine));
        request.setMachineIds(List.of(MACHINE_ID, OTHER_MACHINE_ID));
    }

    private void runsTheUninstall() {
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(apiServiceAudit).requestUninstall(any(), any());
    }
}
