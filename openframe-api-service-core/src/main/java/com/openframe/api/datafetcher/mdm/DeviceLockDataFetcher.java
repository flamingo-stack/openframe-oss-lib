package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.device.mdm.LockWindowsDeviceInput;
import com.openframe.api.service.mdm.DeviceLockService;
import com.openframe.data.document.device.Machine;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@RequiresPermission(Permissions.DEVICES_MANAGE)
@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@Validated
@RequiredArgsConstructor
public class DeviceLockDataFetcher {

    private final DeviceLockService deviceLockService;

    @DgsMutation
    public Machine lockWindowsDevice(@InputArgument @Valid LockWindowsDeviceInput input,
                                     @AuthenticationPrincipal AuthPrincipal principal) {
        String requestedBy = requireHumanUserId(principal);
        String machineId = input.getMachineId();
        return deviceLockService.lockWindowsDevice(machineId, requestedBy);
    }
}
