package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.mdm.RecoveryKey;
import com.openframe.api.service.mdm.RecoveryKeyService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@RequiresPermission(Permissions.DEVICES_MANAGE)
@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@RequiredArgsConstructor
public class RecoveryKeyDataFetcher {

    private final RecoveryKeyService recoveryKeyService;

    @DgsMutation
    public RecoveryKey revealRecoveryKey(@InputArgument String machineId,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        String viewedBy = requireHumanUserId(principal);
        return recoveryKeyService.revealRecoveryKey(machineId, viewedBy);
    }
}
