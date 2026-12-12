package com.openframe.api.service.rmm.fleet;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.tool.model.ToolConnectionAgentIdView;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.StringUtils.isNumeric;

@Component
@RequiredArgsConstructor
public class FleetHostIdResolver {

    private final ToolConnectionRepository toolConnectionRepository;
    private final TenantIdProvider tenantIdProvider;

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
        return toolConnectionRepository.findByTenantIdAndMachineIdInAndToolType(tenantIdProvider.getTenantId(),
                        machineIds, ToolType.FLEET_MDM).stream()
                .filter(connection -> isNumeric(connection.getAgentToolId()))
                .collect(Collectors.toMap(ToolConnectionAgentIdView::getMachineId,
                        connection -> Long.valueOf(connection.getAgentToolId()), (first, second) -> first));
    }
}
