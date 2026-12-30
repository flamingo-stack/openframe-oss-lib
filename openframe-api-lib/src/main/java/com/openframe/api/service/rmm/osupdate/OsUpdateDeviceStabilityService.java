package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the stored stability of updates on devices. It neither rates an install nor changes a stored rating.
 */
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateDeviceStabilityService {

    private final OsUpdateStabilityRepository osUpdateStabilityRepository;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    // The stability of each of the updates on each of the devices, by machineId and then identifier: of the latest
    // install of the update there. No entry = never rated there.
    public Map<String, Map<String, OsUpdateStabilityResponse>> findStabilities(Collection<String> machineIds,
                                                                               Collection<String> identifiers) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdateStability> stabilities = osUpdateStabilityRepository
                .findByTenantIdAndMachineIdInAndIdentifierIn(tenantId, machineIds, identifiers);
        Map<String, Map<String, OsUpdateStability>> latestByMachineId = new HashMap<>();
        for (OsUpdateStability stability : stabilities) {
            latestByMachineId.computeIfAbsent(stability.getMachineId(), machineId -> new HashMap<>())
                    .merge(stability.getIdentifier(), stability, OsUpdateDeviceStabilityService::later);
        }
        Map<String, Map<String, OsUpdateStabilityResponse>> stabilityByMachineId = new HashMap<>();
        latestByMachineId.forEach((machineId, latestByIdentifier) ->
                stabilityByMachineId.put(machineId, toStabilityResponses(latestByIdentifier)));
        return stabilityByMachineId;
    }

    private Map<String, OsUpdateStabilityResponse> toStabilityResponses(
            Map<String, OsUpdateStability> latestByIdentifier) {
        Map<String, OsUpdateStabilityResponse> stabilityByIdentifier = new HashMap<>();
        latestByIdentifier.forEach((identifier, latest) ->
                stabilityByIdentifier.put(identifier, osUpdateResponseMapper.toStabilityResponse(latest)));
        return stabilityByIdentifier;
    }

    private static OsUpdateStability later(OsUpdateStability first, OsUpdateStability second) {
        return second.getInstalledAt().isAfter(first.getInstalledAt()) ? second : first;
    }
}
