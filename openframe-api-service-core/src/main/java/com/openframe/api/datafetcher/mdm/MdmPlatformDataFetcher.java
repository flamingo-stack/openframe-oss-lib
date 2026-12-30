package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsQuery;
import com.openframe.api.dto.mdm.MdmPlatformStatus;
import com.openframe.api.service.mdm.MdmPlatformService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;

@RequiresPermission(Permissions.DEVICES_VIEW)
@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@RequiredArgsConstructor
public class MdmPlatformDataFetcher {

    private final MdmPlatformService mdmPlatformService;

    @DgsQuery
    public List<MdmPlatformStatus> mdmPlatforms() {
        return mdmPlatformService.platforms();
    }
}
