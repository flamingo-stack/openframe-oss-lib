package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.service.rmm.osupdate.OsUpdateTenantStabilityService;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

// The tenant stability of every update of a page in one batch, by update identifier.
@DgsDataLoader(name = "osUpdateTenantStabilityDataLoader")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateTenantStabilityDataLoader implements BatchLoader<String, OsUpdateTenantStability> {

    private final OsUpdateTenantStabilityService osUpdateTenantStabilityService;

    @Override
    public CompletionStage<List<OsUpdateTenantStability>> load(List<String> identifiers) {
        Map<String, OsUpdateTenantStability> tenantStabilityByIdentifier =
                osUpdateTenantStabilityService.findTenantStabilities(identifiers);
        List<OsUpdateTenantStability> orderedTenantStabilities = identifiers.stream()
                .map(identifier -> tenantStabilityByIdentifier.getOrDefault(identifier, OsUpdateTenantStability.NONE))
                .toList();
        return CompletableFuture.completedFuture(orderedTenantStabilities);
    }
}
