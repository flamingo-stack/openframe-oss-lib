package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dataloader.WindowsMdmEnrollmentCountDataLoader;
import com.openframe.api.dto.shared.MutationDeleteInput;
import com.openframe.api.dto.shared.MutationDeletePayload;
import com.openframe.api.service.mdm.WindowsDeviceMdmReader;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.CreateInput;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.ProfileConnection;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.ProfileFilterInput;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.RuleInput;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.UpdateInput;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceState;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.Profile;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.document.organization.Organization;
import com.openframe.security.authentication.AuthPrincipal;
import graphql.relay.Connection;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Exposes Windows configuration profiles and their device results to the dashboard. */
@DgsComponent
@RequiredArgsConstructor
public class WindowsMdmProfileDataFetcher {

    private final WindowsMdmProfileDashboardService profileDashboard;

    @DgsQuery
    public List<Profile> mdmProfiles(@InputArgument String platform, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.listWindowsProfilesForPlatform(platform, principal);
    }

    @DgsQuery
    public ProfileConnection mdmProfilesConnection(
            @InputArgument String platform, @InputArgument String search, @InputArgument ProfileFilterInput filter,
            @InputArgument Integer first, @InputArgument String after, @InputArgument Integer last,
            @InputArgument String before, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.getWindowsProfilePage(platform, search, filter, first, after, last, before, principal);
    }

    @DgsQuery
    public Profile mdmProfile(@InputArgument String id, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.findWindowsProfileById(id, principal);
    }

    @DgsQuery
    public MdmProfileIncidentRule mdmProfileIncidentDefaults(@AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.getWindowsProfileIncidentDefaults(principal);
    }

    @DgsData(parentType = "Organization", field = "windowsMdmEnrolledDeviceCount")
    public CompletableFuture<Integer> customerEnrolledDeviceCount(DgsDataFetchingEnvironment environment,
                                                                   @AuthenticationPrincipal AuthPrincipal principal) {
        DataLoader<String, Integer> loader = environment.getDataLoader(WindowsMdmEnrollmentCountDataLoader.NAME);
        return profileDashboard.loadCustomerEnrolledWindowsDeviceCount(environment.<Organization>getSource(), principal, loader::load);
    }

    @DgsQuery
    public Connection<DeviceState> mdmProfileDevices(
            @InputArgument String profileId, @InputArgument List<WindowsProfileStatus> statuses,
            @InputArgument Integer first, @InputArgument String after, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.getWindowsProfileDevicePage(profileId, statuses, first, after, principal);
    }

    @DgsMutation
    public Profile createMdmProfile(@InputArgument CreateInput input, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.createWindowsProfile(input, principal);
    }

    @DgsMutation
    public Profile updateMdmProfile(@InputArgument UpdateInput input, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.updateWindowsProfileAssignmentAndIncidentRule(input, principal);
    }

    @DgsMutation
    public MutationDeletePayload deleteMdmProfile(@InputArgument MutationDeleteInput input,
                                                   @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.deleteWindowsProfile(input, principal);
    }

    @DgsMutation
    public DeviceState retryMdmProfile(@InputArgument String profileId, @InputArgument String machineId,
                                       @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.retryWindowsProfileOnDevice(profileId, machineId, principal);
    }

    @DgsMutation
    public MdmProfileIncidentRule updateMdmProfileIncidentDefaults(
            @InputArgument RuleInput input, @InputArgument Boolean applyToExisting,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.updateWindowsProfileIncidentDefaults(input, applyToExisting, principal);
    }

    @DgsData(parentType = "Machine", field = "mdm")
    public WindowsDeviceMdmReader.View machineMdm(DgsDataFetchingEnvironment environment,
                                                   @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.findWindowsDeviceMdmView(environment.getSource(), principal);
    }

    @DgsData(parentType = "MdmProfileIncidentRule", field = "ticketStatusId")
    public String ticketStatusId(DgsDataFetchingEnvironment environment) {
        return profileDashboard.encodeIncidentTicketStatusId(environment.getSource());
    }

    @DgsData(parentType = "MdmProfileIncidentRule", field = "ticketAssigneeId")
    public String ticketAssigneeId(DgsDataFetchingEnvironment environment) {
        return profileDashboard.encodeIncidentTicketAssigneeId(environment.getSource());
    }
}
