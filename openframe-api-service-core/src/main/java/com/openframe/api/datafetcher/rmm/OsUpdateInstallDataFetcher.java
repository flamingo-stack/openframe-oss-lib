package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallRequestResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateInstallService;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;

import java.util.List;

@DgsComponent
@Validated
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateInstallDataFetcher {

    private final OsUpdateInstallService osUpdateInstallService;

    @DgsMutation
    public OsUpdateInstallRequestResponse installOsUpdates(@InputArgument @Valid OsUpdateInstallInput input) {
        String userId = getCurrentUserId();
        return osUpdateInstallService.installOsUpdates(input, userId, ExecutionSource.MANUAL);
    }

    @DgsMutation
    public OsUpdateInstallRequestResponse retryFailedOsUpdates(@InputArgument @Valid OsUpdateInstallInput input) {
        String userId = getCurrentUserId();
        return osUpdateInstallService.retryFailedOsUpdates(input, userId, ExecutionSource.MANUAL);
    }

    @DgsQuery
    public List<OsUpdateInstallPreviewResponse> osUpdateInstallPreview(@InputArgument @Valid OsUpdateInstallInput input,
                                                                      @InputArgument Boolean failedOnly) {
        boolean onlyFailed = Boolean.TRUE.equals(failedOnly);
        return osUpdateInstallService.previewInstall(input, onlyFailed);
    }

    private String getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Jwt jwt = (Jwt) authentication.getPrincipal();
        return AuthPrincipal.fromJwt(jwt).getId();
    }
}
