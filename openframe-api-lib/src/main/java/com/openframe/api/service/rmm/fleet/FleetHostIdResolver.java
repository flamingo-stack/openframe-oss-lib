package com.openframe.api.service.rmm.fleet;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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

    public Map<String, Long> resolveAll(Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return Map.of();
        }
        return toolConnectionRepository.findByMachineIdIn(List.copyOf(machineIds)).stream()
                .filter(connection -> connection.getToolType() == ToolType.FLEET_MDM)
                .filter(connection -> isNumeric(connection.getAgentToolId()))
                .collect(Collectors.toMap(ToolConnection::getMachineId, connection -> Long.valueOf(connection.getAgentToolId()),
                        (first, second) -> first));
    }
}
