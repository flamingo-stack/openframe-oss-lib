package com.openframe.stream.service.software;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
public class FleetHostTenantResolver {

    private final ToolConnectionRepository toolConnectionRepository;

    // a miss is not cached: the host may connect to OpenFrame a moment later
    @Cacheable(value = "fleetHostTenant", key = "#hostId", unless = "#result == null")
    public Optional<String> tenantIdOf(Long hostId) {
        return toolConnectionRepository
                .findFirstByAgentToolIdAndToolTypeOrderByConnectedAtDesc(String.valueOf(hostId), ToolType.FLEET_MDM)
                .map(ToolConnection::getTenantId);
    }
}
