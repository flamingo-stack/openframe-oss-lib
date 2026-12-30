package com.openframe.api.service.rmm.software;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.fleet.FleetHostSoftware;
import com.openframe.data.document.fleet.FleetHostSoftwareInstalledPath;
import com.openframe.data.document.fleet.FleetSoftware;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.fleet.FleetHostSoftwareInstalledPathRepository;
import com.openframe.data.repository.fleet.FleetHostSoftwareRepository;
import com.openframe.data.repository.fleet.FleetSoftwareRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetSoftwareInstallationResolverTest {

    private static final String TENANT = "t1";
    private static final Long TITLE = 42L;

    @Mock private ToolConnectionRepository toolConnectionRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private FleetSoftwareRepository fleetSoftwareRepository;
    @Mock private FleetHostSoftwareRepository fleetHostSoftwareRepository;
    @Mock private FleetHostSoftwareInstalledPathRepository fleetHostSoftwareInstalledPathRepository;

    @InjectMocks private FleetSoftwareInstallationResolver resolver;

    @Test
    void machineIdsByTitleId_activeConnectedDevices_listedUnderTheTitle() {
        // setup: two versions of the title, one device on each
        titleHasVersions(software(1L, TITLE), software(2L, TITLE));
        tenantConnections(connection("m1", "100"), connection("m2", "200"));
        activeMachines("m1", "m2");
        installed(Set.of(1L, 2L), Set.of(100L, 200L), row(100L, 1L), row(200L, 2L));

        // execution
        Map<Long, List<String>> result = resolver.machineIdsByTitleId(TENANT, List.of(TITLE));

        // verifications
        assertThat(result.get(TITLE)).containsExactlyInAnyOrder("m1", "m2");
    }

    @Test
    void machineIdsByTitleId_frozenDeviceAndUnusableHostIds_leftOut() {
        // setup: m2 is not among the active machines, m3 and m4 have no numeric Fleet host id
        titleHasVersions(software(1L, TITLE));
        tenantConnections(connection("m1", "100"), connection("m2", "200"), connection("m3", ""),
                connection("m4", "abc"));
        activeMachines("m1", "m3", "m4");
        installed(Set.of(1L), Set.of(100L), row(100L, 1L));

        // execution
        Map<Long, List<String>> result = resolver.machineIdsByTitleId(TENANT, List.of(TITLE));

        // verifications
        assertThat(result.get(TITLE)).containsExactly("m1");
    }

    @Test
    void machineIdsOutsideUserApplicationsByTitleId_copyOnlyInUsersFolder_deviceLeftOut() {
        // setup: m1 has the app only in the user's folder, m2 in both, m3 has no path row
        titleHasVersions(software(1L, TITLE));
        tenantConnections(connection("m1", "100"), connection("m2", "200"), connection("m3", "300"));
        activeMachines("m1", "m2", "m3");
        installed(Set.of(1L), Set.of(100L, 200L, 300L), row(100L, 1L), row(200L, 1L), row(300L, 1L));
        machineConnections(List.of("m1", "m2", "m3"),
                connection("m1", "100"), connection("m2", "200"), connection("m3", "300"));
        when(fleetHostSoftwareInstalledPathRepository
                .findBySoftwareIdInAndHostIdIn(Set.of(1L), Set.of(100L, 200L, 300L)))
                .thenReturn(List.of(
                        path(100L, 1L, "/Users/alice/Applications/Slack.app"),
                        path(200L, 1L, "/Users/bob/Applications/Slack.app"),
                        path(200L, 1L, "/Applications/Slack.app")));

        // execution
        Map<Long, List<String>> result =
                resolver.machineIdsOutsideUserApplicationsByTitleId(TENANT, List.of(TITLE));

        // verifications
        assertThat(result.get(TITLE)).containsExactlyInAnyOrder("m2", "m3");
    }

    @Test
    void userApplicationsOnlyTitleIds_oneTitleOnlyInUsersFolder_thatTitleReturned() {
        // setup
        machineConnections(List.of("m1"), connection("m1", "100"));
        when(fleetHostSoftwareInstalledPathRepository.findByHostIdIn(Set.of(100L))).thenReturn(List.of(
                path(100L, 1L, "/Users/alice/Applications/Slack.app"),
                path(100L, 2L, "/Applications/Zoom.app")));
        when(fleetSoftwareRepository.findAllById(Set.of(1L, 2L)))
                .thenReturn(List.of(software(1L, TITLE), software(2L, 43L)));

        // execution
        Set<Long> result = resolver.userApplicationsOnlyTitleIds(TENANT, "m1");

        // verifications
        assertThat(result).containsExactly(TITLE);
    }

    @Test
    void caskTokensByMachineId_installedCask_lowerCaseTokenOfThatDevice() {
        // setup
        FleetSoftware cask = FleetSoftware.builder().id(7L).name("HiddenBar").build();
        when(fleetSoftwareRepository.findBySource("homebrew_casks")).thenReturn(List.of(cask));
        machineConnections(List.of("m1", "m2"), connection("m1", "100"), connection("m2", "200"));
        installed(Set.of(7L), Set.of(100L, 200L), row(100L, 7L));

        // execution
        Map<String, Set<String>> result = resolver.caskTokensByMachineId(TENANT, List.of("m1", "m2"));

        // verifications
        assertThat(result).containsOnly(Map.entry("m1", Set.of("hiddenbar")));
    }

    @Test
    void caskTokensByMachineId_noDevices_nothingRead() {
        // execution
        Map<String, Set<String>> result = resolver.caskTokensByMachineId(TENANT, List.of());

        // verifications
        assertThat(result).isEmpty();
        verifyNoInteractions(fleetSoftwareRepository, toolConnectionRepository, fleetHostSoftwareRepository);
    }

    private void titleHasVersions(FleetSoftware... versions) {
        when(fleetSoftwareRepository.findByTitleIdIn(List.of(TITLE))).thenReturn(List.of(versions));
    }

    private void tenantConnections(ToolConnection... connections) {
        when(toolConnectionRepository.findByTenantIdAndToolTypeAndStatus(
                TENANT, ToolType.FLEET_MDM, ConnectionStatus.CONNECTED)).thenReturn(List.of(connections));
    }

    private void machineConnections(List<String> machineIds, ToolConnection... connections) {
        when(toolConnectionRepository.findByTenantIdAndMachineIdInAndToolTypeAndStatus(
                TENANT, machineIds, ToolType.FLEET_MDM, ConnectionStatus.CONNECTED)).thenReturn(List.of(connections));
    }

    private void activeMachines(String... machineIds) {
        List<MachineIdView> views = java.util.Arrays.stream(machineIds).map(machineId -> {
            MachineIdView view = mock(MachineIdView.class);
            when(view.getMachineId()).thenReturn(machineId);
            return view;
        }).toList();
        when(machineRepository.findMachineIdsByMachineIdInAndStatusNotIn(
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.eq(DeviceStatus.FROZEN)))
                .thenReturn(views);
    }

    private void installed(Set<Long> softwareIds, Set<Long> hostIds, FleetHostSoftware... rows) {
        when(fleetHostSoftwareRepository.findBySoftwareIdInAndHostIdIn(softwareIds, hostIds))
                .thenReturn(List.of(rows));
    }

    private static FleetSoftware software(Long id, Long titleId) {
        return FleetSoftware.builder().id(id).titleId(titleId).build();
    }

    private static ToolConnection connection(String machineId, String hostId) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId(machineId);
        connection.setAgentToolId(hostId);
        return connection;
    }

    private static FleetHostSoftware row(Long hostId, Long softwareId) {
        return FleetHostSoftware.builder().hostId(hostId).softwareId(softwareId).build();
    }

    private static FleetHostSoftwareInstalledPath path(Long hostId, Long softwareId, String installedPath) {
        return FleetHostSoftwareInstalledPath.builder()
                .hostId(hostId).softwareId(softwareId).installedPath(installedPath).build();
    }
}
