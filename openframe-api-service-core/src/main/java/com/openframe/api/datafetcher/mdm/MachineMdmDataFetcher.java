package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.service.device.DeviceMdmService;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.data.document.device.Machine;
import graphql.execution.DataFetcherResult;
import lombok.RequiredArgsConstructor;

import java.util.List;

@DgsComponent
@RequiredArgsConstructor
public class MachineMdmDataFetcher {

    private final DeviceMdmService deviceMdmService;
    private final WindowsMdmProfileDashboardService profileDashboard;

    @DgsData(parentType = "Machine", field = "mdm")
    public DataFetcherResult<DeviceMdmResponse> mdm(DgsDataFetchingEnvironment dfe) {
        Machine machine = dfe.getSource();
        if (!deviceMdmService.hasMdm(machine)) {
            return null;
        }
        DeviceMdmResponse mdm = deviceMdmService.mdmOf(machine);
        return DataFetcherResult.<DeviceMdmResponse>newResult()
                .data(mdm)
                .localContext(machine)
                .build();
    }

    @DgsData(parentType = "DeviceMdm", field = "profiles")
    public List<DeviceProfile> profiles(DgsDataFetchingEnvironment dfe) {
        Machine machine = dfe.getLocalContext();
        return profileDashboard.findWindowsDeviceProfiles(machine);
    }
}
