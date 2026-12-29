package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.openframe.api.dto.mdm.MacEnrollmentLink;
import com.openframe.api.service.mdm.MacEnrollmentLinkService;
import com.openframe.featureflags.MacMdmFlag;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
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
public class MacEnrollmentDataFetcher {

    private final MacEnrollmentLinkService macEnrollmentLinkService;

    @DgsMutation
    public MacEnrollmentLink revealMacEnrollmentLink(@AuthenticationPrincipal AuthPrincipal principal) {
        String viewedBy = requireHumanUserId(principal);
        return macEnrollmentLinkService.revealMacEnrollmentLink(viewedBy);
    }
}
