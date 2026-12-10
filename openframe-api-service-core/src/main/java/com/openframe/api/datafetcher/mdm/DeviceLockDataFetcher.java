package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.device.LockWindowsDeviceInput;
import com.openframe.api.service.device.DeviceLockService;
import com.openframe.data.document.device.Machine;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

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
        String message = input.getMessage();
        return deviceLockService.lockWindowsDevice(machineId, message, requestedBy);
    }
}
