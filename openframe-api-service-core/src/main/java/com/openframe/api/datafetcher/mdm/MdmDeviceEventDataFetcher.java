package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.mdm.MdmDeviceEvent;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.mapper.GraphQLMdmDeviceEventMapper;
import com.openframe.api.service.mdm.MdmDeviceEventService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@RequiresPermission(Permissions.DEVICES_VIEW)
@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@RequiredArgsConstructor
public class MdmDeviceEventDataFetcher {

    private final MdmDeviceEventService mdmDeviceEventService;
    private final GraphQLMdmDeviceEventMapper mapper;

    @DgsQuery
    public GenericConnection<GenericEdge<MdmDeviceEvent>> mdmDeviceEvents(@InputArgument String machineId,
                                                                          @InputArgument Integer first,
                                                                          @InputArgument String after) {
        CursorPaginationCriteria pagination = mapper.toCursorPaginationCriteria(first, after);
        GenericQueryResult<MdmDeviceEvent> events = mdmDeviceEventService.events(machineId, pagination);
        return mapper.toConnection(events);
    }
}
