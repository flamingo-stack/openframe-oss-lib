package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.mdm.OrganizationLockScreenMessage;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.service.mdm.LockScreenMessageService;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.util.concurrent.CompletableFuture;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;

@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
@RequiredArgsConstructor
public class LockScreenMessageDataFetcher {

    private static final String USER_DATA_LOADER = "userDataLoader";

    private final LockScreenMessageService lockScreenMessageService;

    @DgsQuery
    public OrganizationLockScreenMessage organizationLockScreenMessage(@InputArgument String organizationId) {
        return lockScreenMessageService.getLockScreenMessage(organizationId);
    }

    @DgsMutation
    @PreAuthorize("hasAnyAuthority('ADMIN', 'OWNER')")
    public OrganizationLockScreenMessage setOrganizationLockScreenMessage(@InputArgument String organizationId,
                                                                          @InputArgument String message,
                                                                          @AuthenticationPrincipal AuthPrincipal principal) {
        String updatedBy = requireHumanUserId(principal);
        return lockScreenMessageService.setLockScreenMessage(organizationId, message, updatedBy);
    }

    @DgsData(parentType = "OrganizationLockScreenMessage", field = "updatedByUser")
    public CompletableFuture<UserResponse> updatedByUser(DgsDataFetchingEnvironment dfe) {
        OrganizationLockScreenMessage source = dfe.getSource();
        String updatedBy = source.getUpdatedBy();
        if (updatedBy == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, UserResponse> loader = dfe.getDataLoader(USER_DATA_LOADER);
        return loader.load(updatedBy);
    }
}
