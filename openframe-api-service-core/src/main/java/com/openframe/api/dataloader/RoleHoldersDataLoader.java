package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.dto.access.RoleHolders;
import com.openframe.api.service.access.RoleService;
import lombok.RequiredArgsConstructor;
import org.dataloader.MappedBatchLoader;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Who holds the roles of a page, in three grouped counts for the whole page instead of three per role. Runs on
 * the request thread: it needs no security context, only the pod's tenant.
 */
@DgsDataLoader(name = RoleHoldersDataLoader.NAME)
@RequiredArgsConstructor
public class RoleHoldersDataLoader implements MappedBatchLoader<String, RoleHolders> {

    /** The loader's name in the DGS registry. */
    public static final String NAME = "roleHoldersDataLoader";

    private final RoleService roleService;

    @Override
    public CompletionStage<Map<String, RoleHolders>> load(Set<String> roleIds) {
        return CompletableFuture.completedFuture(roleService.holdersOf(roleIds));
    }
}
