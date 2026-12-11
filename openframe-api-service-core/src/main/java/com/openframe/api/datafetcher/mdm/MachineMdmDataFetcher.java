package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.service.device.DeviceMdmService;
import com.openframe.data.document.device.Machine;
import lombok.RequiredArgsConstructor;

@DgsComponent
@RequiredArgsConstructor
public class MachineMdmDataFetcher {

    private final DeviceMdmService deviceMdmService;

    @DgsData(parentType = "Machine", field = "mdm")
    public DeviceMdmResponse mdm(DgsDataFetchingEnvironment dfe) {
        Machine machine = dfe.getSource();
        if (!deviceMdmService.hasMdm(machine)) {
            return null;
        }
        return deviceMdmService.mdmOf(machine);
    }
}
