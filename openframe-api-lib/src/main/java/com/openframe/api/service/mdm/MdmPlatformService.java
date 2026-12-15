package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.MdmPlatform;
import com.openframe.api.dto.mdm.MdmPlatformStatus;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.MachineRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class MdmPlatformService {

    private final FleetMdmClientProvider fleetProvider;
    private final MachineRepository machineRepository;

    public List<MdmPlatformStatus> platforms() {
        boolean connected = fleetProvider.client().isWindowsMdmEnabled();
        long enrolled = machineRepository.countByStatusInAndOsTypeAndMdmEnrollmentState(DeviceStatus.CONNECTED,
                OsType.WINDOWS, DeviceMdmEnrollmentState.MANAGED);
        MdmPlatformStatus windows = MdmPlatformStatus.builder()
                .platform(MdmPlatform.WINDOWS)
                .connected(connected)
                .enrolledDevices(Math.toIntExact(enrolled))
                .build();
        return List.of(windows);
    }
}
