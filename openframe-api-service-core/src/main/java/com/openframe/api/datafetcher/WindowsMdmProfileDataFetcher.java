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
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.authentication.AuthPrincipal;
import graphql.execution.DataFetcherResult;
import graphql.relay.Connection;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Exposes Windows configuration profiles and their device results to the dashboard. */
@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@RequiredArgsConstructor
public class WindowsMdmProfileDataFetcher {

    private static final String DEVICE_CONNECTION_TYPE = "MdmProfileDeviceConnection";
    private static final String FILTERED_COUNT_FIELD = "filteredCount";

    private final WindowsMdmProfileDashboardService profileDashboard;

    @DgsQuery
    @RequiresPermission(Permissions.DEVICES_VIEW)
    public List<Profile> mdmProfiles(@InputArgument String platform, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.listWindowsProfilesForPlatform(platform, principal);
    }

    @DgsQuery
    @RequiresPermission(Permissions.DEVICES_VIEW)
    public ProfileConnection mdmProfilesConnection(
            @InputArgument String platform, @InputArgument String search, @InputArgument ProfileFilterInput filter,
            @InputArgument Integer first, @InputArgument String after, @InputArgument Integer last,
            @InputArgument String before, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.getWindowsProfilePage(platform, search, filter, first, after, last, before, principal);
    }

    @DgsQuery
    @RequiresPermission(Permissions.DEVICES_VIEW)
    public Profile mdmProfile(@InputArgument String id, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.findWindowsProfileById(id, principal);
    }

    @DgsQuery
    @RequiresPermission(Permissions.DEVICES_VIEW)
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
    @RequiresPermission(Permissions.DEVICES_VIEW)
    public DataFetcherResult<Connection<DeviceState>> mdmProfileDevices(
            @InputArgument String profileId, @InputArgument List<String> organizationIds,
            @InputArgument List<WindowsProfileStatus> statuses,
            @InputArgument Integer first, @InputArgument String after, @AuthenticationPrincipal AuthPrincipal principal) {
        Connection<DeviceState> page = profileDashboard.getWindowsProfileDevicePage(profileId, organizationIds, statuses,
                first, after, principal);
        return DataFetcherResult.<Connection<DeviceState>>newResult()
                .data(page)
                .localContext(new DeviceFilter(profileId, organizationIds, statuses))
                .build();
    }

    @DgsData(parentType = DEVICE_CONNECTION_TYPE, field = FILTERED_COUNT_FIELD)
    public int filteredCount(DgsDataFetchingEnvironment environment, @AuthenticationPrincipal AuthPrincipal principal) {
        DeviceFilter filter = environment.getLocalContext();
        return profileDashboard.countWindowsProfileDevices(filter.profileId(), filter.organizationIds(), filter.statuses(),
                principal);
    }

    @DgsMutation
    @RequiresPermission(Permissions.DEVICES_MANAGE)
    public Profile createMdmProfile(@InputArgument CreateInput input, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.createWindowsProfile(input, principal);
    }

    @DgsMutation
    @RequiresPermission(Permissions.DEVICES_MANAGE)
    public Profile updateMdmProfile(@InputArgument UpdateInput input, @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.updateWindowsProfileAssignmentAndIncidentRule(input, principal);
    }

    @DgsMutation
    @RequiresPermission(Permissions.DEVICES_MANAGE)
    public MutationDeletePayload deleteMdmProfile(@InputArgument MutationDeleteInput input,
                                                   @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.deleteWindowsProfile(input, principal);
    }

    @DgsMutation
    @RequiresPermission(Permissions.DEVICES_MANAGE)
    public DeviceState retryMdmProfile(@InputArgument String profileId, @InputArgument String machineId,
                                       @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.retryWindowsProfileOnDevice(profileId, machineId, principal);
    }

    @DgsMutation
    @RequiresPermission(Permissions.DEVICES_MANAGE)
    public MdmProfileIncidentRule updateMdmProfileIncidentDefaults(
            @InputArgument RuleInput input, @InputArgument Boolean applyToExisting,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return profileDashboard.updateWindowsProfileIncidentDefaults(input, applyToExisting, principal);
    }

    @DgsData(parentType = "MdmProfileIncidentRule", field = "ticketStatusId")
    public String ticketStatusId(DgsDataFetchingEnvironment environment) {
        return profileDashboard.encodeIncidentTicketStatusId(environment.getSource());
    }

    @DgsData(parentType = "MdmProfileIncidentRule", field = "ticketAssigneeId")
    public String ticketAssigneeId(DgsDataFetchingEnvironment environment) {
        return profileDashboard.encodeIncidentTicketAssigneeId(environment.getSource());
    }

    /** Shares the device-page filters with the connection count resolver. */
    private record DeviceFilter(String profileId, List<String> organizationIds, List<WindowsProfileStatus> statuses) {}
}
