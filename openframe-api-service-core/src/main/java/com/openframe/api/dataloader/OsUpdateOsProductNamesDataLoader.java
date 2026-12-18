package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.service.rmm.osupdate.OsUpdateService;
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

@DgsDataLoader(name = "osUpdateOsProductNamesDataLoader")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateOsProductNamesDataLoader implements BatchLoader<OsUpdateDeviceCountsKey, List<String>> {

    private final OsUpdateService osUpdateService;

    @Override
    public CompletionStage<List<List<String>>> load(List<OsUpdateDeviceCountsKey> osUpdateDeviceCountsKeys) {
        Map<OsUpdateDeviceScope, List<String>> osUpdateIdsByDeviceScope = osUpdateDeviceCountsKeys.stream()
                .collect(Collectors.groupingBy(OsUpdateDeviceCountsKey::getOsUpdateDeviceScope, LinkedHashMap::new,
                        Collectors.mapping(OsUpdateDeviceCountsKey::getOsUpdateId, Collectors.toList())));
        Map<OsUpdateDeviceCountsKey, List<String>> osProductNamesByKey = new HashMap<>();
        osUpdateIdsByDeviceScope.forEach((osUpdateDeviceScope, osUpdateIds) -> {
            Map<String, List<String>> osProductNamesByOsUpdateId =
                    osUpdateService.findOsProductNames(osUpdateIds, osUpdateDeviceScope);
            osUpdateIds.forEach(osUpdateId -> osProductNamesByKey.put(
                    OsUpdateDeviceCountsKey.builder().osUpdateId(osUpdateId).osUpdateDeviceScope(osUpdateDeviceScope)
                            .build(),
                    osProductNamesByOsUpdateId.getOrDefault(osUpdateId, List.of())));
        });
        List<List<String>> orderedOsProductNames = osUpdateDeviceCountsKeys.stream()
                .map(osProductNamesByKey::get)
                .toList();
        return CompletableFuture.completedFuture(orderedOsProductNames);
    }
}
