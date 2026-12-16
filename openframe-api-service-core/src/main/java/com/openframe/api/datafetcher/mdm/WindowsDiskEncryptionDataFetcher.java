package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dataloader.OrganizationDataLoader;
import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.api.dto.mdm.UpdateWindowsDiskEncryptionInput;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.service.mdm.DiskEncryptionOrganizations;
import com.openframe.api.service.mdm.WindowsDiskEncryptionService;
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

    private final WindowsDiskEncryptionService windowsDiskEncryptionService;
    private final DiskEncryptionOrganizations diskEncryptionOrganizations;

    @DgsQuery
    public WindowsDiskEncryption windowsDiskEncryption() {
        return windowsDiskEncryptionService.getWindowsDiskEncryption();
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

    @DgsData(parentType = "DiskEncryptionOrganization", field = "organization")
    public CompletableFuture<Organization> organization(DgsDataFetchingEnvironment dfe) {
        DiskEncryptionOrganization source = dfe.getSource();
        DataLoader<String, Organization> loader = dfe.getDataLoader(OrganizationDataLoader.NAME);
        return loader.load(source.getOrganizationId());
    }
}
