package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.service.access.RoleService;
import lombok.RequiredArgsConstructor;
import org.dataloader.MappedBatchLoader;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * The roles on a page of employees or invitations, by role id, in one read of the stored roles. Runs on the
 * request thread: it needs no security context, only the pod's tenant.
 */
@DgsDataLoader(name = RoleDataLoader.NAME)
@RequiredArgsConstructor
public class RoleDataLoader implements MappedBatchLoader<String, RoleView> {

    /** The loader's name in the DGS registry. */
    public static final String NAME = "roleDataLoader";

    private final RoleService roleService;

    @Override
    public CompletionStage<Map<String, RoleView>> load(Set<String> roleIds) {
        return CompletableFuture.completedFuture(roleService.describeRoles(roleIds));
    }
}
