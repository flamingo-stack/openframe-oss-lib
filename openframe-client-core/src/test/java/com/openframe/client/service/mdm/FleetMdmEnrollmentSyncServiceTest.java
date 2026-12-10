package com.openframe.client.service.mdm;

import com.openframe.client.service.agentregistration.fleet.FleetMdmClients;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.DeviceMdmEnrollmentRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.model.Host;
import com.openframe.sdk.fleetmdm.model.HostMdm;
import com.openframe.sdk.fleetmdm.model.HostSearchRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmEnrollmentSyncServiceTest {

    private static final String TENANT_ID = "tenant-1";

    @Mock private FleetMdmClients fleetMdmClients;
    @Mock private FleetMdmClient fleet;
    @Mock private ToolConnectionRepository toolConnectionRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private DeviceMdmEnrollmentRecorder recorder;
    @Mock private TenantIdProvider tenantIdProvider;

    private FleetMdmEnrollmentSyncService service;

    @BeforeEach
    void setUp() {
        service = new FleetMdmEnrollmentSyncService(fleetMdmClients, toolConnectionRepository, machineRepository,
                recorder, new FleetMdmEnrollmentMapper(), tenantIdProvider);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(fleetMdmClients.client()).thenReturn(fleet);
    }

    @Test
    void sync_windowsHostEnrolledInThisFleet_recordsItManagedOverTheUnknownState() {
        // setup
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(managedHost(7L)));
        stubConnections(connection("m-1", "7"));
        stubMachines(windowsMachine("m-1", null));
        when(recorder.record(eq(TENANT_ID), eq("m-1"), eq(null), any())).thenReturn(true);

        // execution
        int changed = service.sync();

        // verifications
        assertThat(changed).isEqualTo(1);
        ArgumentCaptor<DeviceMdmEnrollment> recorded = ArgumentCaptor.forClass(DeviceMdmEnrollment.class);
        verify(recorder).record(eq(TENANT_ID), eq("m-1"), eq(null), recorded.capture());
        assertThat(recorded.getValue().getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
        verify(toolConnectionRepository).findByTenantIdAndAgentToolIdInAndToolTypeAndStatus(
                TENANT_ID, Set.of("7"), ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
    }

    @Test
    void sync_stateUnchanged_writesNothing() {
        // setup
        DeviceMdmEnrollment managed = new FleetMdmEnrollmentMapper().next(null, managedHost(7L), Instant.EPOCH);
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(managedHost(7L)));
        stubConnections(connection("m-1", "7"));
        stubMachines(windowsMachine("m-1", managed));

        // execution
        int changed = service.sync();

        // verifications
        assertThat(changed).isZero();
        verify(recorder, never()).record(anyString(), anyString(), any(), any());
    }

    @Test
    void sync_changedState_passesThePreviousStateAsTheWriteCondition() {
        // setup
        DeviceMdmEnrollment pending = DeviceMdmEnrollment.builder().state(DeviceMdmEnrollmentState.PENDING).build();
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(managedHost(7L)));
        stubConnections(connection("m-1", "7"));
        stubMachines(windowsMachine("m-1", pending));

        // execution
        service.sync();

        // verifications
        verify(recorder).record(eq(TENANT_ID), eq("m-1"), eq(DeviceMdmEnrollmentState.PENDING), any());
    }

    @Test
    void sync_nonWindowsHost_isNotLookedUp() {
        // setup
        Host mac = managedHost(8L);
        mac.setPlatform("darwin");
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(mac));

        // execution
        service.sync();

        // verifications
        verify(toolConnectionRepository, never()).findByTenantIdAndAgentToolIdInAndToolTypeAndStatus(
                anyString(), anyCollection(), any(), any());
        verify(recorder, never()).record(anyString(), anyString(), any(), any());
    }

    @Test
    void sync_machineThatIsNotWindows_isLeftAlone() {
        // setup
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(managedHost(7L)));
        stubConnections(connection("m-1", "7"));
        Machine mac = windowsMachine("m-1", null);
        mac.setOsType(OsType.MAC_OS);
        stubMachines(mac);

        // execution
        int changed = service.sync();

        // verifications
        assertThat(changed).isZero();
        verify(recorder, never()).record(anyString(), anyString(), any(), any());
    }

    @Test
    void sync_writeRefusedBecauseTheStateMovedOn_isNotCountedAsChanged() {
        // setup
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(managedHost(7L), managedHost(8L)));
        stubConnections(connection("m-1", "7"), connection("m-2", "8"));
        stubMachines(windowsMachine("m-1", null), windowsMachine("m-2", null));
        when(recorder.record(eq(TENANT_ID), eq("m-1"), eq(null), any())).thenReturn(true);
        when(recorder.record(eq(TENANT_ID), eq("m-2"), eq(null), any())).thenReturn(false);

        // execution
        int changed = service.sync();

        // verifications
        assertThat(changed).isEqualTo(1);
    }

    @Test
    void sync_fullPage_readsTheNextPageOrderedById() {
        // setup
        List<Host> fullPage = IntStream.range(0, FleetMdmEnrollmentSyncService.HOSTS_PER_PAGE)
                .mapToObj(id -> managedHost((long) id))
                .toList();
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(fullPage, List.of());
        when(toolConnectionRepository.findByTenantIdAndAgentToolIdInAndToolTypeAndStatus(
                anyString(), anyCollection(), any(), any())).thenReturn(List.of());

        // execution
        service.sync();

        // verifications
        ArgumentCaptor<HostSearchRequest> pages = ArgumentCaptor.forClass(HostSearchRequest.class);
        verify(fleet, times(2)).searchHosts(pages.capture());
        assertThat(pages.getAllValues()).extracting(HostSearchRequest::getPage).containsExactly(0, 1);
        assertThat(pages.getAllValues()).extracting(HostSearchRequest::getPerPage)
                .containsOnly(FleetMdmEnrollmentSyncService.HOSTS_PER_PAGE);
        assertThat(pages.getAllValues()).extracting(HostSearchRequest::getOrderKey).containsOnly("id");
    }

    private void stubConnections(ToolConnection... connections) {
        when(toolConnectionRepository.findByTenantIdAndAgentToolIdInAndToolTypeAndStatus(
                eq(TENANT_ID), anyCollection(), eq(ToolType.FLEET_MDM), eq(ConnectionStatus.CONNECTED)))
                .thenReturn(List.of(connections));
    }

    private void stubMachines(Machine... machines) {
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT_ID), anyCollection()))
                .thenAnswer(invocation -> {
                    Collection<String> ids = invocation.getArgument(1);
                    List<Machine> found = new ArrayList<>();
                    for (Machine machine : machines) {
                        if (ids.contains(machine.getMachineId())) {
                            found.add(machine);
                        }
                    }
                    return found;
                });
    }

    private static Host managedHost(Long id) {
        Host host = new Host();
        host.setId(id);
        host.setPlatform("windows");
        host.setOsVersion("Windows 11 Pro 23H2");
        host.setMdm(HostMdm.builder().enrollmentStatus("On (manual)").name("Fleet").connectedToFleet(true).build());
        return host;
    }

    private static ToolConnection connection(String machineId, String hostId) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId(machineId);
        connection.setAgentToolId(hostId);
        return connection;
    }

    private static Machine windowsMachine(String machineId, DeviceMdmEnrollment enrollment) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTenantId(TENANT_ID);
        machine.setOsType(OsType.WINDOWS);
        machine.setMdmEnrollment(enrollment);
        return machine;
    }
}
