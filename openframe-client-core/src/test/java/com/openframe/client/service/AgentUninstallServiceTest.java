package com.openframe.client.service;

import com.openframe.data.service.mdm.FleetHostDeletionRequests;
import com.openframe.client.event.DeviceUninstalledEvent;
import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.core.exception.ConflictException;
import com.openframe.client.service.validator.ClientSecretValidator;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.oauth.OAuthClientRepository;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import com.openframe.delivery.track.DeliveryTracker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;

import static com.openframe.core.exception.ErrorCode.CLIENT_SECRET_INVALID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentUninstallServiceTest {

    private static final String MACHINE = "m-1";
    private static final String TENANT = "t-1";
    private static final String SECRET = "secret";
    private static final String AGENT_ROLE = "AGENT";

    @Mock private OAuthClientRepository oauthClientRepository;
    @Mock private ClientSecretValidator clientSecretValidator;
    @Mock private MachineRepository machineRepository;
    @Mock private ToolConnectionService toolConnectionService;
    @Mock private InstalledAgentService installedAgentService;
    @Mock private DeletedMachineCleanup deletedMachineCleanup;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private AgentAudit agentAudit;
    @Mock private DeliveryTracker deliveryTracker;
    @Mock private FleetHostDeletionRequests fleetHostDeletionRequests;

    @InjectMocks private AgentUninstallService service;

    private Machine machineIs(DeviceStatus status) {
        Machine m = new Machine();
        m.setMachineId(MACHINE);
        m.setTenantId(TENANT);
        m.setStatus(status);
        OAuthClient client = new OAuthClient();
        client.setRoles(new String[]{AGENT_ROLE});
        when(oauthClientRepository.findByMachineId(MACHINE)).thenReturn(Optional.of(client));
        when(machineRepository.findOnPrimaryByMachineId(MACHINE)).thenReturn(Optional.of(m));
        return m;
    }

    private LifecycleChange activeMachineIsDeleted(List<String> scriptScheduleIds) {
        Machine machine = machineIs(DeviceStatus.ONLINE);
        LifecycleChange change = new LifecycleChange(machine, scriptScheduleIds, List.of());
        when(deletedMachineCleanup.markDeleted(machine)).thenReturn(change);
        return change;
    }

    private void auditRunsTheUninstall() {
        doAnswer(call -> {
            call.<Runnable>getArgument(3).run();
            return null;
        }).when(agentAudit).uninstall(eq(MACHINE), eq(List.of(AGENT_ROLE)), eq(TENANT), any(Runnable.class));
    }

    @Test
    void uninstall_wrongSecret_throwsTheRefusalWithoutDeregisteringOrAnUninstallEvent() {
        OAuthClient client = new OAuthClient();
        when(oauthClientRepository.findByMachineId(MACHINE)).thenReturn(Optional.of(client));
        InvalidClientSecretException refused =
                new InvalidClientSecretException(CLIENT_SECRET_INVALID, "Invalid client secret");
        doThrow(refused).when(clientSecretValidator).validate(client, "wrong", AuditVia.UNINSTALL);

        assertThatThrownBy(() -> service.uninstall(MACHINE, "wrong")).isSameAs(refused);
        verifyNoInteractions(machineRepository, deletedMachineCleanup, agentAudit);
    }

    @Test
    void uninstall_deviceRemovedFromSchedules_recordsTheRemovalsInsideTheAuditedUninstall() {
        LifecycleChange change = activeMachineIsDeleted(List.of("schedule-1"));
        service.uninstall(MACHINE, SECRET);
        ArgumentCaptor<Runnable> work = ArgumentCaptor.forClass(Runnable.class);
        verify(agentAudit).uninstall(eq(MACHINE), eq(List.of(AGENT_ROLE)), eq(TENANT), work.capture());

        work.getValue().run();

        verify(agentAudit).recordScheduleRemovals(change);
    }

    @Test
    @DisplayName("uninstall marks the machine DELETED, cleans up schedules and publishes DeviceUninstalledEvent")
    void uninstallDeletesAndPublishes() {
        Machine machine = machineIs(DeviceStatus.PENDING_DELETION);
        auditRunsTheUninstall();
        Machine deleted = new Machine();
        deleted.setMachineId(MACHINE);
        deleted.setTenantId(TENANT);
        deleted.setStatus(DeviceStatus.DELETED);
        when(deletedMachineCleanup.markDeleted(machine)).thenReturn(new LifecycleChange(deleted, List.of(), List.of()));

        service.uninstall(MACHINE, SECRET);

        InOrder order = inOrder(deletedMachineCleanup, toolConnectionService, installedAgentService);
        order.verify(deletedMachineCleanup).markDeleted(machine);
        order.verify(toolConnectionService).disconnectAll(MACHINE);
        order.verify(installedAgentService).disconnectAll(MACHINE);
        verify(deliveryTracker).cancelAllOf(MACHINE, "the device is gone");
        verify(machineRepository, never()).save(any());
        ArgumentCaptor<DeviceUninstalledEvent> event = ArgumentCaptor.forClass(DeviceUninstalledEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().getMachine()).isSameAs(deleted);
        verify(fleetHostDeletionRequests).request(deleted);
    }

    @Test
    @DisplayName("an already DELETED machine repeats schedule cleanup without republishing or an uninstall event")
    void alreadyDeletedRetriesScheduleCleanup() {
        Machine machine = machineIs(DeviceStatus.DELETED);
        when(deletedMachineCleanup.markDeleted(machine)).thenReturn(new LifecycleChange(machine, List.of(), List.of()));

        service.uninstall(MACHINE, SECRET);

        verify(deletedMachineCleanup).markDeleted(machine);
        verify(fleetHostDeletionRequests).request(machine);
        verifyNoInteractions(eventPublisher, agentAudit);
    }

    @Test
    @DisplayName("a machine without a document publishes nothing")
    void missingMachinePublishesNothing() {
        when(oauthClientRepository.findByMachineId(MACHINE)).thenReturn(Optional.of(new OAuthClient()));
        when(machineRepository.findOnPrimaryByMachineId(MACHINE)).thenReturn(Optional.empty());

        service.uninstall(MACHINE, SECRET);

        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("a machine document removed between the read and the write publishes nothing")
    void machineGoneBeforeTheWrite_publishesNothing() {
        Machine machine = machineIs(DeviceStatus.ONLINE);
        auditRunsTheUninstall();
        when(deletedMachineCleanup.markDeleted(machine)).thenThrow(new ConflictException("device changed"));
        when(machineRepository.findOnPrimaryByMachineId(MACHINE)).thenReturn(Optional.of(machine), Optional.empty());

        service.uninstall(MACHINE, SECRET);

        verifyNoInteractions(toolConnectionService, installedAgentService, eventPublisher, fleetHostDeletionRequests);
    }

    @Test
    void uninstall_machineChangedByAnotherWriterAndStillThere_throwsTheConflict() {
        Machine machine = machineIs(DeviceStatus.ONLINE);
        auditRunsTheUninstall();
        ConflictException conflict = new ConflictException("device changed");
        when(deletedMachineCleanup.markDeleted(machine)).thenThrow(conflict);

        assertThatThrownBy(() -> service.uninstall(MACHINE, SECRET)).isSameAs(conflict);
        verifyNoInteractions(toolConnectionService, installedAgentService, eventPublisher);
    }
}
