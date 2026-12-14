package com.openframe.api.service.rmm.fleet;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static org.apache.commons.lang3.StringUtils.isNumeric;

@Component
@RequiredArgsConstructor
public class FleetHostIdResolver {

    private final ToolConnectionRepository toolConnectionRepository;

    public long resolve(String machineId) {
        String agentToolId = toolConnectionRepository.findByMachineIdAndToolType(machineId, ToolType.FLEET_MDM)
                .map(ToolConnection::getAgentToolId)
                .orElse(null);
        if (!isNumeric(agentToolId)) {
            throw new BadRequestException("The device is not connected to Fleet");
        }
        return Long.parseLong(agentToolId);
    }
}
