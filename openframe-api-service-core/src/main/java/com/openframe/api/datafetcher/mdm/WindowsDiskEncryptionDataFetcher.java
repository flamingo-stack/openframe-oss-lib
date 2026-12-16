package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dataloader.OrganizationDataLoader;
import com.openframe.api.dto.EdgePageInfo;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.mdm.DiskEncryptionDeviceConnection;
import com.openframe.api.dto.mdm.DiskEncryptionDevicePage;
import com.openframe.api.dto.mdm.DiskEncryptionDeviceStatus;
import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.api.dto.mdm.UpdateWindowsDiskEncryptionInput;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.service.mdm.DiskEncryptionOrganizations;
import com.openframe.api.service.mdm.WindowsDiskEncryptionDevices;
import com.openframe.api.service.mdm.WindowsDiskEncryptionService;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@DgsComponent
@Validated
@RequiredArgsConstructor
public class WindowsDiskEncryptionDataFetcher {

    private static final String MACHINE_DATA_LOADER = "machineDataLoader";

    private final WindowsDiskEncryptionService windowsDiskEncryptionService;
    private final DiskEncryptionOrganizations diskEncryptionOrganizations;
    private final WindowsDiskEncryptionDevices windowsDiskEncryptionDevices;

    @DgsQuery
    public WindowsDiskEncryption windowsDiskEncryption() {
        return windowsDiskEncryptionService.getWindowsDiskEncryption();
    }

    @DgsQuery
    public DiskEncryptionDeviceConnection windowsDiskEncryptionDevices(@InputArgument List<String> organizationIds,
                                                                       @InputArgument List<DiskEncryptionState> states,
                                                                       @InputArgument Integer first,
                                                                       @InputArgument String after,
                                                                       @AuthenticationPrincipal AuthPrincipal principal) {
        requireHumanUserId(principal);
        DiskEncryptionDevicePage page = windowsDiskEncryptionDevices.page(organizationIds, states, first, after);
        List<GenericEdge<DiskEncryptionDeviceStatus>> edges = page.getEntries().stream()
                .map(entry -> new GenericEdge<>(entry.getDevice(), entry.getCursor()))
                .toList();
        PageInfo pageInfo = EdgePageInfo.of(edges, page.isHasNextPage(), page.isHasPreviousPage());
        return DiskEncryptionDeviceConnection.builder()
                .edges(edges)
                .pageInfo(pageInfo)
                .filteredCount(page.getFilteredCount())
                .build();
    }

    @DgsMutation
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
}
