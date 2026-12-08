package com.openframe.api.service.rmm.fleet;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

import static org.apache.commons.lang3.StringUtils.isNumeric;

@Component
@RequiredArgsConstructor
public class FleetHostIds {

    private final ToolConnectionRepository toolConnectionRepository;

    public Optional<Long> findFleetHostId(String machineId) {
        return toolConnectionRepository.findByMachineIdAndToolType(machineId, ToolType.FLEET_MDM)
                .map(ToolConnection::getAgentToolId)
                .filter(agentToolId -> isNumeric(agentToolId))
                .map(Long::valueOf);
    }

}
