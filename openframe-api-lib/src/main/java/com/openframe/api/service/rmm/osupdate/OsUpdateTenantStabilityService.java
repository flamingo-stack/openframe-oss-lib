package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstalledTogether;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstalledTogetherCount;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityCounts;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import com.openframe.data.service.TenantIdProvider;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateTenantStabilityService {

    private static final int INSTALLED_TOGETHER_LIMIT = 5;
    private static final Comparator<OsUpdateInstalledTogetherCount> MOST_DEVICES_FIRST = Comparator
            .comparingInt(OsUpdateInstalledTogetherCount::getDeviceCount).reversed()
            .thenComparing(OsUpdateInstalledTogetherCount::getTogetherIdentifier);

    private final OsUpdateStabilityRepository osUpdateStabilityRepository;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;
    private final OsUpdateTenantStabilityMetrics osUpdateTenantStabilityMetrics;
    private final OsUpdateRatingStatistics osUpdateRatingStatistics;

    // The stability of each update across the devices that installed it, each device by its latest install of it.
    // An update no device installed has NONE.
    public Map<String, OsUpdateTenantStability> findTenantStabilities(Collection<String> identifiers) {
        if (identifiers.isEmpty()) {
            return Map.of();
        }
        Timer.Sample started = osUpdateTenantStabilityMetrics.start();
        String tenantId = tenantIdProvider.getTenantId();

        Map<String, OsUpdateStabilityCounts> countsByIdentifier = countLatestInstalls(tenantId, identifiers);
        Map<String, List<OsUpdateInstalledTogetherCount>> mostTogetherByIdentifier =
                findMostInstalledTogether(tenantId, identifiers);
        Map<String, String> titleByIdentifier = findTogetherTitles(tenantId, mostTogetherByIdentifier);

        Map<String, OsUpdateTenantStability> tenantStabilityByIdentifier =
                toTenantStabilities(identifiers, countsByIdentifier, mostTogetherByIdentifier, titleByIdentifier);
        osUpdateTenantStabilityMetrics.recordComputed(started);
        return tenantStabilityByIdentifier;
    }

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

    private Map<String, OsUpdateStabilityCounts> countLatestInstalls(String tenantId, Collection<String> identifiers) {
        return osUpdateStabilityRepository.countLatestInstalls(tenantId, identifiers, Instant.now()).stream()
                .collect(Collectors.toMap(OsUpdateStabilityCounts::getIdentifier, Function.identity()));
    }

    // By update, the updates most often installed together with it, most devices first.
    private Map<String, List<OsUpdateInstalledTogetherCount>> findMostInstalledTogether(
            String tenantId, Collection<String> identifiers) {
        return osUpdateStabilityRepository.countInstalledTogether(tenantId, identifiers).stream()
                .collect(Collectors.groupingBy(OsUpdateInstalledTogetherCount::getIdentifier,
                        Collectors.collectingAndThen(Collectors.toList(),
                                OsUpdateTenantStabilityService::keepMostDevices)));
    }

    private static List<OsUpdateInstalledTogetherCount> keepMostDevices(
            List<OsUpdateInstalledTogetherCount> together) {
        return together.stream()
                .sorted(MOST_DEVICES_FIRST)
                .limit(INSTALLED_TOGETHER_LIMIT)
                .toList();
    }

    private Map<String, String> findTogetherTitles(
            String tenantId, Map<String, List<OsUpdateInstalledTogetherCount>> mostTogetherByIdentifier) {
        List<String> togetherIdentifiers = toTogetherIdentifiers(mostTogetherByIdentifier);
        if (togetherIdentifiers.isEmpty()) {
            return Map.of();
        }
        return osUpdateStabilityRepository.findTitles(tenantId, togetherIdentifiers).stream()
                .filter(stability -> stability.getTitle() != null)
                .collect(Collectors.toMap(OsUpdateStability::getIdentifier, OsUpdateStability::getTitle));
    }

    private static List<String> toTogetherIdentifiers(
            Map<String, List<OsUpdateInstalledTogetherCount>> mostTogetherByIdentifier) {
        return mostTogetherByIdentifier.values().stream()
                .flatMap(List::stream)
                .map(OsUpdateInstalledTogetherCount::getTogetherIdentifier)
                .distinct()
                .toList();
    }

    private Map<String, OsUpdateTenantStability> toTenantStabilities(
            Collection<String> identifiers, Map<String, OsUpdateStabilityCounts> countsByIdentifier,
            Map<String, List<OsUpdateInstalledTogetherCount>> mostTogetherByIdentifier,
            Map<String, String> titleByIdentifier) {
        Map<String, OsUpdateTenantStability> tenantStabilityByIdentifier = new HashMap<>();
        for (String identifier : identifiers) {
            OsUpdateStabilityCounts counts = countsByIdentifier.get(identifier);
            List<OsUpdateInstalledTogetherCount> mostTogether =
                    mostTogetherByIdentifier.getOrDefault(identifier, List.of());
            tenantStabilityByIdentifier.put(identifier, toTenantStability(counts, mostTogether, titleByIdentifier));
        }
        return tenantStabilityByIdentifier;
    }

    private OsUpdateTenantStability toTenantStability(OsUpdateStabilityCounts counts,
                                                      List<OsUpdateInstalledTogetherCount> mostTogether,
                                                      Map<String, String> titleByIdentifier) {
        if (counts == null) {
            return OsUpdateTenantStability.NONE;
        }
        List<Double> scores = osUpdateRatingStatistics.findSortedScores(counts.getScores());
        int blueScreenDeviceCount = counts.getBlueScreenDeviceCount();
        double expectedBlueScreenDeviceCount =
                osUpdateRatingStatistics.countExpectedBlueScreenDevices(counts.getExpectedBlueScreens());
        boolean problem =
                osUpdateRatingStatistics.isProblem(scores, blueScreenDeviceCount, expectedBlueScreenDeviceCount);
        return OsUpdateTenantStability.builder()
                .ratedDeviceCount(scores.size())
                .collectingDeviceCount(counts.getCollectingDeviceCount())
                .medianScore(osUpdateRatingStatistics.findMedian(scores))
                .worseDeviceCount(osUpdateRatingStatistics.countWorse(scores))
                .blueScreenDeviceCount(blueScreenDeviceCount)
                .expectedBlueScreenDeviceCount(roundToTenth(expectedBlueScreenDeviceCount))
                .problem(problem)
                .installedTogether(toInstalledTogether(counts.getDeviceCount(), mostTogether, titleByIdentifier))
                .build();
    }

    private static List<OsUpdateInstalledTogether> toInstalledTogether(
            double deviceCount, List<OsUpdateInstalledTogetherCount> mostTogether,
            Map<String, String> titleByIdentifier) {
        return mostTogether.stream()
                .map(together -> OsUpdateInstalledTogether.builder()
                        .identifier(together.getTogetherIdentifier())
                        .title(titleByIdentifier.get(together.getTogetherIdentifier()))
                        .share(together.getDeviceCount() / deviceCount)
                        .build())
                .toList();
    }

    private static double roundToTenth(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
