package com.openframe.api.dataloader;

import com.openframe.security.access.SecurityContextExecutors;
import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.service.device.MachinePackageManagerService;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

@DgsDataLoader(name = PackageManagerInstallingDataLoader.NAME)
@RequiredArgsConstructor
public class PackageManagerInstallingDataLoader implements BatchLoader<String, Boolean> {

    public static final String NAME = "packageManagerInstallingDataLoader";

    private final MachinePackageManagerService machinePackageManagerService;

    @Override
    public CompletionStage<List<Boolean>> load(List<String> bootstrapExecutionIds) {
        return CompletableFuture.supplyAsync(() -> installingFor(bootstrapExecutionIds), SecurityContextExecutors.commonPool());
    }

    private List<Boolean> installingFor(List<String> bootstrapExecutionIds) {
        Set<String> installing = machinePackageManagerService.installingAmong(bootstrapExecutionIds);
        return bootstrapExecutionIds.stream()
                .map(installing::contains)
                .toList();
    }
}
