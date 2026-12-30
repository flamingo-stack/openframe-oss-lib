package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dataloader.OrganizationDataLoader;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.mdm.DiskEncryptionDeviceStatus;
import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.api.dto.mdm.UpdateWindowsDiskEncryptionInput;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.service.mdm.DiskEncryptionOrganizations;
import com.openframe.api.service.mdm.WindowsDiskEncryptionDevices;
import com.openframe.api.service.mdm.WindowsDiskEncryptionService;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@Validated
@RequiredArgsConstructor
public class WindowsDiskEncryptionDataFetcher {

    private static final String MACHINE_DATA_LOADER = "machineDataLoader";

    private final WindowsDiskEncryptionService windowsDiskEncryptionService;
    private final DiskEncryptionOrganizations diskEncryptionOrganizations;
    private final WindowsDiskEncryptionDevices windowsDiskEncryptionDevices;

    @DgsQuery
    @RequiresPermission(Permissions.DEVICES_VIEW)
    public WindowsDiskEncryption windowsDiskEncryption() {
        return windowsDiskEncryptionService.getWindowsDiskEncryption();
    }

    @DgsQuery
    @RequiresPermission(Permissions.DEVICES_VIEW)
    public CountedGenericConnection<GenericEdge<DiskEncryptionDeviceStatus>> windowsDiskEncryptionDevices(
            @InputArgument List<String> organizationIds, @InputArgument List<DiskEncryptionState> states,
            @InputArgument Integer first, @InputArgument String after,
            @AuthenticationPrincipal AuthPrincipal principal) {
        requireHumanUserId(principal);
        CountedGenericQueryResult<DiskEncryptionDeviceStatus> page =
                windowsDiskEncryptionDevices.page(organizationIds, states, first, after);
        List<GenericEdge<DiskEncryptionDeviceStatus>> edges = page.getItems().stream()
                .map(WindowsDiskEncryptionDataFetcher::edge)
                .toList();
        return CountedGenericConnection.<GenericEdge<DiskEncryptionDeviceStatus>>builder()
                .edges(edges)
                .pageInfo(page.getPageInfo())
                .filteredCount(page.getFilteredCount())
                .build();
    }

    @DgsMutation
    @RequiresPermission(Permissions.DEVICES_MANAGE)
    public WindowsDiskEncryption updateWindowsDiskEncryption(@InputArgument @Valid UpdateWindowsDiskEncryptionInput input,
                                                             @AuthenticationPrincipal AuthPrincipal principal) {
        String updatedBy = requireHumanUserId(principal);
        List<String> organizationIds = input.getOrganizationIds();
        return windowsDiskEncryptionService.updateWindowsDiskEncryption(organizationIds, updatedBy);
    }

    @DgsData(parentType = "WindowsDiskEncryption", field = "organizations")
    public List<DiskEncryptionOrganization> organizations(DgsDataFetchingEnvironment dfe) {
        WindowsDiskEncryption source = dfe.getSource();
        return diskEncryptionOrganizations.list(source.getOrganizationIds());
    }

    @DgsData(parentType = "DiskEncryptionDeviceStatus", field = "machine")
    public CompletableFuture<Machine> machine(DgsDataFetchingEnvironment dfe) {
        DiskEncryptionDeviceStatus device = dfe.getSource();
        DataLoader<String, Machine> machines = dfe.getDataLoader(MACHINE_DATA_LOADER);
        return machines.load(device.getMachineId());
    }

    @DgsData(parentType = "DiskEncryptionOrganization", field = "organization")
    public CompletableFuture<Organization> organization(DgsDataFetchingEnvironment dfe) {
        DiskEncryptionOrganization source = dfe.getSource();
        DataLoader<String, Organization> loader = dfe.getDataLoader(OrganizationDataLoader.NAME);
        return loader.load(source.getOrganizationId());
    }

    private static GenericEdge<DiskEncryptionDeviceStatus> edge(DiskEncryptionDeviceStatus device) {
        String cursor = WindowsDiskEncryptionDevices.cursorOf(device);
        return new GenericEdge<>(device, cursor);
    }
}
