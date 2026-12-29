package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.tool.model.ToolConnectionAgentIdView;
import com.openframe.data.service.TenantIdProvider;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@Service
public class WindowsDiskEncryptionHosts {

    public static final Set<DeviceStatus> IN_ORGANIZATION = EnumSet.complementOf(EnumSet.copyOf(DeviceStatus.FROZEN));

    // The flags of MacMdmFlag, which this module can't depend on
    static final String MAC_MDM = "openframe.fe-feature-flag.mac-mdm";
    static final String WINDOWS_MDM_PROFILES = "openframe.fe-feature-flag.windows-mdm-profiles";

    private final MachineRepository machineRepository;
    private final ToolConnectionRepository toolConnectionRepository;
    private final TenantIdProvider tenantIdProvider;
    private final Set<OsType> osTypes;

    public WindowsDiskEncryptionHosts(MachineRepository machineRepository,
                                      ToolConnectionRepository toolConnectionRepository,
                                      TenantIdProvider tenantIdProvider, Environment environment) {
        this.machineRepository = machineRepository;
        this.toolConnectionRepository = toolConnectionRepository;
        this.tenantIdProvider = tenantIdProvider;
        this.osTypes = isMacMdmEnabled(environment)
                ? EnumSet.of(OsType.WINDOWS, OsType.MAC_OS)
                : EnumSet.of(OsType.WINDOWS);
    }

    public List<Long> fleetHostIds(Collection<String> organizationIds) {
        if (organizationIds.isEmpty()) {
            return List.of();
        }
        List<String> machineIds = machineRepository.findByStatusInAndOsTypeInAndOrganizationIdIn(IN_ORGANIZATION,
                        osTypes, organizationIds)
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

    private static boolean isMacMdmEnabled(Environment environment) {
        return isEnabled(environment, MAC_MDM) && isEnabled(environment, WINDOWS_MDM_PROFILES);
    }

    private static boolean isEnabled(Environment environment, String flag) {
        return Boolean.parseBoolean(environment.getProperty(flag));
    }
}
