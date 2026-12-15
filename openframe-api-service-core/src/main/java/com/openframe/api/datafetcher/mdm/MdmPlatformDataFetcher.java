package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsQuery;
import com.openframe.api.dto.mdm.MdmPlatformStatus;
import com.openframe.api.service.mdm.MdmPlatformService;
import lombok.RequiredArgsConstructor;

import java.util.List;

@DgsComponent
@RequiredArgsConstructor
public class MdmPlatformDataFetcher {

    private final MdmPlatformService mdmPlatformService;

    @DgsQuery
    public List<MdmPlatformStatus> mdmPlatforms() {
        return mdmPlatformService.platforms();
    }
}
