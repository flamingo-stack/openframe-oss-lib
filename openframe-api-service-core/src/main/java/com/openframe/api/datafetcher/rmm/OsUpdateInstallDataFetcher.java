package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallRequestResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateInstallService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;

@DgsComponent
@Validated
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateInstallDataFetcher {

    private final OsUpdateInstallService osUpdateInstallService;

    @DgsMutation
    public OsUpdateInstallRequestResponse installOsUpdates(@InputArgument @Valid OsUpdateInstallInput input) {
        return osUpdateInstallService.installOsUpdates(input);
    }

    @DgsMutation
    public OsUpdateInstallRequestResponse retryFailedOsUpdates(@InputArgument @Valid OsUpdateInstallInput input) {
        return osUpdateInstallService.retryFailedOsUpdates(input);
    }

    @DgsQuery
    public OsUpdateInstallPreviewResponse osUpdateInstallPreview(@InputArgument @Valid OsUpdateInstallInput input) {
        return osUpdateInstallService.previewInstall(input);
    }

    @DgsQuery
    public OsUpdateInstallPreviewResponse osUpdateRetryFailedPreview(
            @InputArgument @Valid OsUpdateInstallInput input) {
        return osUpdateInstallService.previewRetryFailed(input);
    }
}
