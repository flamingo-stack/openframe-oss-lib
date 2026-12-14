package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.tool.model.ToolConnectionAgentIdView;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WindowsDiskEncryptionHostsTest {

    private static final String TENANT_ID = "tenant-1";

    @Mock private MachineRepository machineRepository;
    @Mock private ToolConnectionRepository toolConnectionRepository;
    @Mock private TenantIdProvider tenantIdProvider;

    @InjectMocks
    private WindowsDiskEncryptionHosts hosts;

    @Test
    void fleetHostIds_windowsPcsOfTheOrganizations_theirTenantsFleetHostIdsSortedOnce() {
        // setup
        givenWindowsMachines(Set.of("org-1", "org-2"), "m-1", "m-2", "m-3", "m-4");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(toolConnectionRepository.findByTenantIdAndMachineIdInAndToolType(TENANT_ID,
                List.of("m-1", "m-2", "m-3", "m-4"), ToolType.FLEET_MDM))
                .thenReturn(List.of(agentId("m-1", "9"), agentId("m-2", "7"), agentId("m-3", "9"),
                        agentId("m-4", "not-a-host-id")));

        // execution
        List<Long> result = hosts.fleetHostIds(List.of("org-1", "org-2"));

        // verifications
        assertThat(result).containsExactly(7L, 9L);
    }

    @Test
    void fleetHostIds_noOrganizations_readsNothing() {
        // execution
        List<Long> result = hosts.fleetHostIds(Set.of());

        // verifications
        assertThat(result).isEmpty();
        verifyNoInteractions(machineRepository, toolConnectionRepository, tenantIdProvider);
    }

    @Test
    void fleetHostIds_organizationsWithoutWindowsPcs_readsNoFleetConnections() {
        // setup
        givenWindowsMachines(Set.of("org-1"));

        // execution
        List<Long> result = hosts.fleetHostIds(Set.of("org-1"));

        // verifications
        assertThat(result).isEmpty();
        verifyNoInteractions(toolConnectionRepository, tenantIdProvider);
    }

    @Test
    void inOrganization_everyStatusButTheFrozenOnes() {
        // execution / verifications
        assertThat(WindowsDiskEncryptionHosts.IN_ORGANIZATION)
                .containsAll(DeviceStatus.CONNECTED)
                .contains(DeviceStatus.PENDING, DeviceStatus.MAINTENANCE)
                .doesNotContainAnyElementsOf(DeviceStatus.FROZEN);
    }

    private void givenWindowsMachines(Set<String> organizationIds, String... machineIds) {
        List<MachineIdView> views = Arrays.stream(machineIds).map(machineId -> (MachineIdView) () -> machineId).toList();
        when(machineRepository.findByStatusInAndOsTypeAndOrganizationIdIn(eq(WindowsDiskEncryptionHosts.IN_ORGANIZATION),
                eq(OsType.WINDOWS), argThat((Collection<String> ids) -> ids != null && Set.copyOf(ids).equals(organizationIds))))
                .thenReturn(views);
    }

    private static ToolConnectionAgentIdView agentId(String machineId, String agentToolId) {
        return new ToolConnectionAgentIdView() {
            @Override
            public String getMachineId() {
                return machineId;
            }

            @Override
            public String getAgentToolId() {
                return agentToolId;
            }
        };
    }
}
