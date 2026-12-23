package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateDeviceStabilityService;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;

// The stability of every update on every device of the batch in one query. Null = the update was never rated there.
@DgsDataLoader(name = "deviceOsUpdateStabilityDataLoader")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceOsUpdateStabilityDataLoader
        implements BatchLoader<DeviceOsUpdateStabilityKey, OsUpdateStabilityResponse> {

    private final OsUpdateDeviceStabilityService osUpdateDeviceStabilityService;

    @Override
    public CompletionStage<List<OsUpdateStabilityResponse>> load(List<DeviceOsUpdateStabilityKey> keys) {
        Set<String> machineIds = keys.stream()
                .map(DeviceOsUpdateStabilityKey::getMachineId)
                .collect(Collectors.toSet());
        Set<String> identifiers = keys.stream()
                .map(DeviceOsUpdateStabilityKey::getIdentifier)
                .collect(Collectors.toSet());
        Map<String, Map<String, OsUpdateStabilityResponse>> stabilityByMachineId =
                osUpdateDeviceStabilityService.findStabilities(machineIds, identifiers);
        List<OsUpdateStabilityResponse> orderedStabilities = keys.stream()
                .map(key -> stabilityByMachineId.getOrDefault(key.getMachineId(), Map.of()).get(key.getIdentifier()))
                .toList();
        return CompletableFuture.completedFuture(orderedStabilities);
    }
}
