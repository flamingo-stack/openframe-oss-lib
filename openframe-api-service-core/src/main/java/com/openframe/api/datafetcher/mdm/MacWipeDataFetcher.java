package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.device.mdm.WipeMacDeviceInput;
import com.openframe.api.service.mdm.DeviceWipeService;
import com.openframe.data.document.device.Machine;
import com.openframe.featureflags.MacMdmFlag;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@RequiresPermission(Permissions.DEVICES_MANAGE)
@ConditionalOnProperty(prefix = MacMdmFlag.PREFIX, name = {MacMdmFlag.KEY, WindowsMdmProfilesFlag.KEY}, havingValue = "true")
@DgsComponent
@Validated
@RequiredArgsConstructor
public class MacWipeDataFetcher {

    private final DeviceWipeService deviceWipeService;

    @DgsMutation
    public Machine wipeMacDevice(@InputArgument @Valid WipeMacDeviceInput input,
                                 @AuthenticationPrincipal AuthPrincipal principal) {
        String requestedBy = requireHumanUserId(principal);
        String machineId = input.getMachineId();
        String confirmation = input.getConfirmation();
        return deviceWipeService.wipeMacDevice(machineId, confirmation, requestedBy);
    }
}
