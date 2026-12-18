package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.service.rmm.osupdate.DeviceOsStateService;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;

@DgsDataLoader(name = DeviceOsProductTypeDataLoader.NAME)
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceOsProductTypeDataLoader implements BatchLoader<String, OsProductType> {

    public static final String NAME = "deviceOsProductTypeDataLoader";

    private final DeviceOsStateService deviceOsStateService;

    @Override
    public CompletionStage<List<OsProductType>> load(List<String> machineIds) {
        Map<String, OsProductType> osProductTypeByMachineId = deviceOsStateService.listDeviceOsStates(machineIds)
                .stream()
                .filter(deviceOsState -> deviceOsState.getOsProductType() != null)
                .collect(Collectors.toMap(DeviceOsState::getMachineId, DeviceOsState::getOsProductType));
        List<OsProductType> orderedOsProductTypes = machineIds.stream()
                .map(osProductTypeByMachineId::get)
                .toList();
        return CompletableFuture.completedFuture(orderedOsProductTypes);
    }
}
