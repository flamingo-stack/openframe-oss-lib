package com.openframe.api.service.rmm.fleet;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetHostIdsTest {

    @Mock private ToolConnectionRepository toolConnectionRepository;

    @InjectMocks
    private FleetHostIds fleetHostIds;

    @Test
    void findFleetHostId_machineWithFleetConnection_returnsItsHostId() {
        // setup
        when(toolConnectionRepository.findByMachineIdAndToolType("m-1", ToolType.FLEET_MDM))
                .thenReturn(Optional.of(connection("m-1", ToolType.FLEET_MDM, "42")));

        // execution / verifications
        assertThat(fleetHostIds.findFleetHostId("m-1")).contains(42L);
    }

    @Test
    void findFleetHostId_fleetAgentIdThatIsNoHostId_returnsNothing() {
        // setup
        when(toolConnectionRepository.findByMachineIdAndToolType("m-1", ToolType.FLEET_MDM))
                .thenReturn(Optional.of(connection("m-1", ToolType.FLEET_MDM, "4C4C4544-0044-3510-8052-B4C04F4B4E33")));

        // execution / verifications
        assertThat(fleetHostIds.findFleetHostId("m-1")).isEmpty();
    }

    private static ToolConnection connection(String machineId, ToolType toolType, String agentToolId) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId(machineId);
        connection.setToolType(toolType);
        connection.setAgentToolId(agentToolId);
        return connection;
    }
}
