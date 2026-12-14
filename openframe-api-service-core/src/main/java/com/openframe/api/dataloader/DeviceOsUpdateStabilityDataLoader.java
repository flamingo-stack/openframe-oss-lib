package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.service.rmm.osupdate.OsUpdateStabilityService;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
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
public class DeviceOsUpdateStabilityDataLoader implements BatchLoader<DeviceOsUpdateStabilityKey, OsUpdateStability> {

    private final OsUpdateStabilityService osUpdateStabilityService;

    @Override
    public CompletionStage<List<OsUpdateStability>> load(List<DeviceOsUpdateStabilityKey> keys) {
        Map<String, List<String>> identifiersByMachineId = keys.stream()
                .collect(Collectors.groupingBy(DeviceOsUpdateStabilityKey::getMachineId, LinkedHashMap::new,
                        Collectors.mapping(DeviceOsUpdateStabilityKey::getIdentifier, Collectors.toList())));
        Map<DeviceOsUpdateStabilityKey, OsUpdateStability> stabilityByKey = new HashMap<>();
        identifiersByMachineId.forEach((machineId, identifiers) -> osUpdateStabilityService
                .findDeviceStabilities(machineId, identifiers)
                .forEach((identifier, stability) -> stabilityByKey.put(
                        DeviceOsUpdateStabilityKey.builder().machineId(machineId).identifier(identifier).build(),
                        stability)));
        List<OsUpdateStability> orderedStabilities = keys.stream()
                .map(stabilityByKey::get)
                .toList();
        return CompletableFuture.completedFuture(orderedStabilities);
    }
}
