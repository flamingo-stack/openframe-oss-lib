package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;

@DgsDataLoader(name = DeviceOsUpdatePolicyDataLoader.NAME)
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceOsUpdatePolicyDataLoader implements BatchLoader<String, OsUpdatePolicyResponse> {

    public static final String NAME = "deviceOsUpdatePolicyDataLoader";

    private final OsUpdatePolicyService osUpdatePolicyService;

    @Override
    public CompletionStage<List<OsUpdatePolicyResponse>> load(List<String> machineIds) {
        Map<String, OsUpdatePolicyResponse> osUpdatePolicyByMachineId =
                osUpdatePolicyService.findPoliciesOfDevices(machineIds);
        List<OsUpdatePolicyResponse> orderedOsUpdatePolicies = machineIds.stream()
                .map(osUpdatePolicyByMachineId::get)
                .collect(Collectors.toList());
        return CompletableFuture.completedFuture(orderedOsUpdatePolicies);
    }
}
