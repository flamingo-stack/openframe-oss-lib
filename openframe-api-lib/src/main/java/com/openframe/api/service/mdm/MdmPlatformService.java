package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.MdmPlatform;
import com.openframe.api.dto.mdm.MdmPlatformStatus;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class MdmPlatformService {

    private final FleetMdmClientProvider fleetProvider;
    private final MachineRepository machineRepository;
    private final TenantIdProvider tenantIdProvider;

    public List<MdmPlatformStatus> platforms() {
        boolean connected = fleetProvider.client().isWindowsMdmEnabled();
        String tenantId = tenantIdProvider.getTenantId();
        long enrolled = machineRepository.countWindowsInMdm(tenantId);
        MdmPlatformStatus windows = MdmPlatformStatus.builder()
                .platform(MdmPlatform.WINDOWS)
                .connected(connected)
                .enrolledDevices(Math.toIntExact(enrolled))
                .build();
        return List.of(windows);
    }
}
