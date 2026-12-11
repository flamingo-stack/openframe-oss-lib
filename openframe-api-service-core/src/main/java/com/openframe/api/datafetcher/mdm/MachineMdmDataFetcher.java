package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.service.device.DeviceMdmService;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.data.document.device.Machine;
import com.openframe.security.authentication.AuthPrincipal;
import graphql.execution.DataFetcherResult;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.util.List;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@DgsComponent
@RequiredArgsConstructor
public class MachineMdmDataFetcher {

    private final DeviceMdmService deviceMdmService;
    private final WindowsMdmProfileDashboardService profileDashboard;

    @DgsData(parentType = "Machine", field = "mdm")
    public DataFetcherResult<DeviceMdmResponse> mdm(DgsDataFetchingEnvironment dfe,
                                                   @AuthenticationPrincipal AuthPrincipal principal) {
        requireHumanUserId(principal);
        Machine machine = dfe.getSource();
        if (!deviceMdmService.isMdmPlatform(machine)) {
            return null;
        }
        DeviceMdmResponse mdm = deviceMdmService.mdmOf(machine);
        return DataFetcherResult.<DeviceMdmResponse>newResult()
                .data(mdm)
                .localContext(machine)
                .build();
    }

    @DgsData(parentType = "DeviceMdm", field = "profiles")
    public List<DeviceProfile> profiles(DgsDataFetchingEnvironment dfe,
                                        @AuthenticationPrincipal AuthPrincipal principal) {
        Machine machine = dfe.getLocalContext();
        return profileDashboard.findWindowsDeviceProfiles(machine, principal);
    }
}
