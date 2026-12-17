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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the stored stability of updates on one device. It neither rates an install nor changes a stored rating.
 */
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateDeviceStabilityService {

    private final OsUpdateStabilityRepository osUpdateStabilityRepository;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    // The stability of each update on one device: of its latest install of it. No entry = never rated there.
    public Map<String, OsUpdateStabilityResponse> findDeviceStabilities(String machineId,
                                                                        Collection<String> identifiers) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdateStability> stabilities = osUpdateStabilityRepository
                .findByTenantIdAndMachineIdAndIdentifierIn(tenantId, machineId, identifiers);
        Map<String, OsUpdateStabilityResponse> stabilityByIdentifier = new HashMap<>();
        for (String identifier : identifiers) {
            findLatest(stabilities, identifier)
                    .map(osUpdateResponseMapper::toStabilityResponse)
                    .ifPresent(latest -> stabilityByIdentifier.put(identifier, latest));
        }
        return stabilityByIdentifier;
    }

    private static Optional<OsUpdateStability> findLatest(List<OsUpdateStability> stabilities, String identifier) {
        return stabilities.stream()
                .filter(stability -> identifier.equals(stability.getIdentifier()))
                .max(Comparator.comparing(OsUpdateStability::getInstalledAt));
    }
}
