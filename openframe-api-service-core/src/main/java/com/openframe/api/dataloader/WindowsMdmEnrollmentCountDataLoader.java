package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.service.mdm.WindowsMdmProfileService;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dataloader.BatchLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Counts eligible Windows PCs for all customers requested by the profile picker. */
@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsDataLoader(name = WindowsMdmEnrollmentCountDataLoader.NAME)
@RequiredArgsConstructor
@Slf4j
public class WindowsMdmEnrollmentCountDataLoader implements BatchLoader<String, Integer> {

    public static final String NAME = "windowsMdmEnrollmentCountDataLoader";

    private final WindowsMdmProfileService profiles;

    @Override
    public CompletionStage<List<Integer>> load(List<String> organizationIds) {
        try {
            Map<String, Integer> counts = profiles.customerEnrolledDeviceCounts(organizationIds);
            return CompletableFuture.completedFuture(organizationIds.stream().map(counts::get).toList());
        } catch (FleetMdmException unavailable) {
            log.debug("Windows MDM enrollment counts unavailable, reason: {}", unavailable.getMessage());
            return CompletableFuture.completedFuture(Collections.nCopies(organizationIds.size(), null));
        }
    }
}
