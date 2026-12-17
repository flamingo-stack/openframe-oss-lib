package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.device.mdm.WipeWindowsDeviceInput;
import com.openframe.api.service.mdm.DeviceWipeService;
import com.openframe.data.document.device.Machine;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@Validated
@RequiredArgsConstructor
public class DeviceWipeDataFetcher {

    private final DeviceWipeService deviceWipeService;

    /** Erases the device. Admin and Owner only. */
    @DgsMutation
    @PreAuthorize("hasAnyAuthority('ADMIN', 'OWNER')")
    public Machine wipeWindowsDevice(@InputArgument @Valid WipeWindowsDeviceInput input,
                                     @AuthenticationPrincipal AuthPrincipal principal) {
        String requestedBy = requireHumanUserId(principal);
        return deviceWipeService.wipeWindowsDevice(input.getMachineId(), input.getConfirmation(), requestedBy);
    }
}
