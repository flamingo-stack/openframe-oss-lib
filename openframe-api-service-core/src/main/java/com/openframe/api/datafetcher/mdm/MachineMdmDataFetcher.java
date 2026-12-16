package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.DiskEncryptionResponse;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.service.mdm.DeviceMdmService;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.data.document.device.Machine;
import com.openframe.security.authentication.AuthPrincipal;
import graphql.execution.DataFetcherResult;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@DgsComponent
@RequiredArgsConstructor
public class MachineMdmDataFetcher {

    private static final String USER_DATA_LOADER = "userDataLoader";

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

    @DgsData(parentType = "DiskEncryption", field = "recoveryKeyLastViewedBy")
    public CompletableFuture<String> recoveryKeyLastViewedBy(DgsDataFetchingEnvironment dfe) {
        DiskEncryptionResponse encryption = dfe.getSource();
        String viewedBy = encryption.getRecoveryKeyLastViewedByUserId();
        if (viewedBy == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, UserResponse> users = dfe.getDataLoader(USER_DATA_LOADER);
        return users.load(viewedBy).thenApply(MachineMdmDataFetcher::nameOf);
    }

    private static String nameOf(UserResponse user) {
        if (user == null) {
            return null;
        }
        String name = Stream.of(user.getFirstName(), user.getLastName())
                .filter(part -> part != null && !part.isBlank())
                .collect(Collectors.joining(" "));
        return name.isEmpty() ? user.getEmail() : name;
    }
}
