package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.device.mdm.WipeWindowsDeviceInput;
import com.openframe.api.service.mdm.DeviceWipeService;
import com.openframe.data.document.device.Machine;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@RequiresPermission(Permissions.DEVICES_MANAGE)
@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@Validated
@RequiredArgsConstructor
public class DeviceWipeDataFetcher {

    private final DeviceWipeService deviceWipeService;

    /** Erases the device: Devices Manage, the same right as the other device changes (decided for design doc #55). */
    @DgsMutation
    public Machine wipeWindowsDevice(@InputArgument @Valid WipeWindowsDeviceInput input,
                                     @AuthenticationPrincipal AuthPrincipal principal) {
        String requestedBy = requireHumanUserId(principal);
        return deviceWipeService.wipeWindowsDevice(input.getMachineId(), input.getConfirmation(), requestedBy);
    }
}
