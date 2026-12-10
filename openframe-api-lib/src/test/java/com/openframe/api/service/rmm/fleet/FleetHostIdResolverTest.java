package com.openframe.api.service.rmm.fleet;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetHostIdResolverTest {

    @Mock private ToolConnectionRepository toolConnectionRepository;

    @InjectMocks
    private FleetHostIdResolver fleetHostIdResolver;

    @Test
    void resolve_machineWithFleetConnection_returnsItsHostId() {
        // setup
        when(toolConnectionRepository.findByMachineIdAndToolType("m-1", ToolType.FLEET_MDM))
                .thenReturn(Optional.of(connection("m-1", ToolType.FLEET_MDM, "42")));

        // execution
        long hostId = fleetHostIdResolver.resolve("m-1");

        // verifications
        assertThat(hostId).isEqualTo(42L);
    }

    @Test
    void resolve_fleetAgentIdThatIsNoHostId_refused() {
        // setup
        when(toolConnectionRepository.findByMachineIdAndToolType("m-1", ToolType.FLEET_MDM))
                .thenReturn(Optional.of(connection("m-1", ToolType.FLEET_MDM, "4C4C4544-0044-3510-8052-B4C04F4B4E33")));

        // execution / verifications
        assertThatThrownBy(() -> fleetHostIdResolver.resolve("m-1"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The device is not connected to Fleet");
    }

    @Test
    void resolve_noFleetConnection_refused() {
        // setup
        when(toolConnectionRepository.findByMachineIdAndToolType("m-1", ToolType.FLEET_MDM))
                .thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> fleetHostIdResolver.resolve("m-1"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The device is not connected to Fleet");
    }

    @Test
    void resolveAll_keepsOnlyFleetHostIds() {
        // setup
        when(toolConnectionRepository.findByMachineIdIn(List.of("m-1", "m-2", "m-3"))).thenReturn(List.of(
                connection("m-1", ToolType.FLEET_MDM, "7"),
                connection("m-2", ToolType.MESHCENTRAL, "8"),
                connection("m-3", ToolType.FLEET_MDM, "not-a-host-id")));

        // execution
        Map<String, Long> hostIds = fleetHostIdResolver.resolveAll(List.of("m-1", "m-2", "m-3"));

        // verifications
        assertThat(hostIds).containsExactly(Map.entry("m-1", 7L));
    }

    @Test
    void resolveAll_noMachines_readsNothing() {
        // execution / verifications
        assertThat(fleetHostIdResolver.resolveAll(List.of())).isEmpty();
        verifyNoInteractions(toolConnectionRepository);
    }

    private static ToolConnection connection(String machineId, ToolType toolType, String agentToolId) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId(machineId);
        connection.setToolType(toolType);
        connection.setAgentToolId(agentToolId);
        return connection;
    }
}
