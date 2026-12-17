package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateDeviceStabilityService;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;

// The stability of every update of a device list in one batch per device. Null = the update was never rated there.
@DgsDataLoader(name = "deviceOsUpdateStabilityDataLoader")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceOsUpdateStabilityDataLoader
        implements BatchLoader<DeviceOsUpdateStabilityKey, OsUpdateStabilityResponse> {

    private final OsUpdateDeviceStabilityService osUpdateDeviceStabilityService;

    @Override
    public CompletionStage<List<OsUpdateStabilityResponse>> load(List<DeviceOsUpdateStabilityKey> keys) {
        Map<String, List<String>> identifiersByMachineId = keys.stream()
                .collect(Collectors.groupingBy(DeviceOsUpdateStabilityKey::getMachineId, LinkedHashMap::new,
                        Collectors.mapping(DeviceOsUpdateStabilityKey::getIdentifier, Collectors.toList())));
        Map<DeviceOsUpdateStabilityKey, OsUpdateStabilityResponse> stabilityByKey = new HashMap<>();
        identifiersByMachineId.forEach((machineId, identifiers) ->
                stabilityByKey.putAll(findDeviceStabilities(machineId, identifiers)));
        List<OsUpdateStabilityResponse> orderedStabilities = keys.stream()
                .map(stabilityByKey::get)
                .toList();
        return CompletableFuture.completedFuture(orderedStabilities);
    }

    private Map<DeviceOsUpdateStabilityKey, OsUpdateStabilityResponse> findDeviceStabilities(String machineId,
                                                                                         List<String> identifiers) {
        return osUpdateDeviceStabilityService.findDeviceStabilities(machineId, identifiers).entrySet().stream()
                .collect(Collectors.toMap(entry -> toKey(machineId, entry.getKey()), Map.Entry::getValue));
    }

    private static DeviceOsUpdateStabilityKey toKey(String machineId, String identifier) {
        return DeviceOsUpdateStabilityKey.builder().machineId(machineId).identifier(identifier).build();
    }
}
