package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.service.rmm.osupdate.OsUpdateDeviceCommandService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@DgsComponent
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateDeviceCommandDataFetcher {

    private final OsUpdateDeviceCommandService osUpdateDeviceCommandService;

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
    public boolean scanDeviceOsUpdates(@InputArgument String machineId) {
        return osUpdateDeviceCommandService.scanOsUpdates(machineId);
    }

    @DgsMutation
    @RequiresPermission(Permissions.DEVICES_MANAGE)
    public boolean restartDevice(@InputArgument String machineId) {
        return osUpdateDeviceCommandService.restartDevice(machineId);
    }
}
