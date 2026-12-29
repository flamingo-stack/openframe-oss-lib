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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static com.openframe.data.service.mdm.WindowsDiskEncryptionHosts.MAC_MDM;
import static com.openframe.data.service.mdm.WindowsDiskEncryptionHosts.WINDOWS_MDM_PROFILES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WindowsDiskEncryptionHostsTest {

    private static final String TENANT_ID = "tenant-1";

    @Mock private MachineRepository machineRepository;
    @Mock private ToolConnectionRepository toolConnectionRepository;
    @Mock private TenantIdProvider tenantIdProvider;

    private final MockEnvironment environment = new MockEnvironment();

    @Test
    void fleetHostIds_windowsPcsOfTheOrganizations_theirTenantsFleetHostIdsSortedOnce() {
        // setup
        givenMachines(EnumSet.of(OsType.WINDOWS), Set.of("org-1", "org-2"), "m-1", "m-2", "m-3", "m-4");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(toolConnectionRepository.findByTenantIdAndMachineIdInAndToolType(TENANT_ID,
                List.of("m-1", "m-2", "m-3", "m-4"), ToolType.FLEET_MDM))
                .thenReturn(List.of(agentId("m-1", "9"), agentId("m-2", "7"), agentId("m-3", "9"),
                        agentId("m-4", "not-a-host-id")));

        // execution
        List<Long> result = hosts().fleetHostIds(List.of("org-1", "org-2"));

        // verifications
        assertThat(result).containsExactly(7L, 9L);
    }

    @Test
    void fleetHostIds_macMdmOn_macsToo() {
        // setup
        environment.setProperty(MAC_MDM, "true");
        environment.setProperty(WINDOWS_MDM_PROFILES, "true");
        givenMachines(EnumSet.of(OsType.WINDOWS, OsType.MAC_OS), Set.of("org-1"), "pc-1", "mac-1");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(toolConnectionRepository.findByTenantIdAndMachineIdInAndToolType(TENANT_ID, List.of("pc-1", "mac-1"),
                ToolType.FLEET_MDM)).thenReturn(List.of(agentId("pc-1", "9"), agentId("mac-1", "7")));

        // execution
        List<Long> result = hosts().fleetHostIds(List.of("org-1"));

        // verifications
        assertThat(result).containsExactly(7L, 9L);
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    void fleetHostIds_oneOfTheFlagsOff_onlyWindowsPcs(String macMdm, String windowsMdmProfiles) {
        // setup
        environment.setProperty(MAC_MDM, macMdm);
        environment.setProperty(WINDOWS_MDM_PROFILES, windowsMdmProfiles);

        // execution
        hosts().fleetHostIds(List.of("org-1"));

        // verifications
        verify(machineRepository).findByStatusInAndOsTypeInAndOrganizationIdIn(WindowsDiskEncryptionHosts.IN_ORGANIZATION,
                EnumSet.of(OsType.WINDOWS), List.of("org-1"));
    }

    @Test
    void fleetHostIds_noOrganizations_readsNothing() {
        // execution
        List<Long> result = hosts().fleetHostIds(Set.of());

        // verifications
        assertThat(result).isEmpty();
        verifyNoInteractions(machineRepository, toolConnectionRepository, tenantIdProvider);
    }

    @Test
    void fleetHostIds_organizationsWithoutWindowsPcs_readsNoFleetConnections() {
        // setup
        givenMachines(EnumSet.of(OsType.WINDOWS), Set.of("org-1"));

        // execution
        List<Long> result = hosts().fleetHostIds(Set.of("org-1"));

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

    private WindowsDiskEncryptionHosts hosts() {
        return new WindowsDiskEncryptionHosts(machineRepository, toolConnectionRepository, tenantIdProvider, environment);
    }

    private void givenMachines(Set<OsType> osTypes, Set<String> organizationIds, String... machineIds) {
        List<MachineIdView> views = Arrays.stream(machineIds).map(machineId -> (MachineIdView) () -> machineId).toList();
        when(machineRepository.findByStatusInAndOsTypeInAndOrganizationIdIn(eq(WindowsDiskEncryptionHosts.IN_ORGANIZATION),
                eq(osTypes), argThat((Collection<String> ids) -> ids != null && Set.copyOf(ids).equals(organizationIds))))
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
