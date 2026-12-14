package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.tool.model.ToolConnectionAgentIdView;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class WindowsDiskEncryptionHosts {

    public static final Set<DeviceStatus> IN_ORGANIZATION = EnumSet.complementOf(EnumSet.copyOf(DeviceStatus.FROZEN));

    private final MachineRepository machineRepository;
    private final ToolConnectionRepository toolConnectionRepository;
    private final TenantIdProvider tenantIdProvider;

    public List<Long> fleetHostIds(Collection<String> organizationIds) {
        if (organizationIds.isEmpty()) {
            return List.of();
        }
        List<String> machineIds = machineRepository.findByStatusInAndOsTypeAndOrganizationIdIn(IN_ORGANIZATION,
                        OsType.WINDOWS, organizationIds)
                .stream()
                .map(MachineIdView::getMachineId)
                .toList();
        if (machineIds.isEmpty()) {
            return List.of();
        }
        return toolConnectionRepository.findByTenantIdAndMachineIdInAndToolType(tenantIdProvider.getTenantId(),
                        machineIds, ToolType.FLEET_MDM)
                .stream()
                .map(ToolConnectionAgentIdView::getAgentToolId)
                .filter(StringUtils::isNumeric)
                .map(Long::valueOf)
                .distinct()
                .sorted()
                .toList();
    }
}
