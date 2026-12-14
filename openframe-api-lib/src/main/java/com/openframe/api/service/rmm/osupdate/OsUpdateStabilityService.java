package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsStabilityFailures;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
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
import java.util.Objects;
import java.util.Optional;

// WARNING: client-core has an OsUpdateStabilityService bean too; the name keeps both in one context.
@Service("apiOsUpdateStabilityService")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateStabilityService {

    // A problem: this share of the rated devices got worse, and at least that many devices...
    private static final double PROBLEM_WORSE_SHARE = 0.1;
    private static final int PROBLEM_MIN_WORSE_DEVICES = 2;
    // ...or this many blue screens at least, unlikely below this chance with the devices' usual rates.
    private static final int PROBLEM_MIN_BLUE_SCREENS = 3;
    private static final double PROBLEM_CHANCE = 0.05;

    private final OsUpdateStabilityRepository osUpdateStabilityRepository;
    private final OsUpdateStabilityProperties osUpdateStabilityProperties;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    // The stability of each update across the devices that installed it. An update no device rated has NONE.
    public Map<String, OsUpdateTenantStability> findTenantStabilities(Collection<String> identifiers) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdateStability> stabilities =
                osUpdateStabilityRepository.findByTenantIdAndIdentifiersIn(tenantId, identifiers);
        Map<String, OsUpdateTenantStability> tenantStabilityByIdentifier = new HashMap<>();
        identifiers.forEach(identifier -> tenantStabilityByIdentifier.put(identifier,
                toTenantStability(stabilitiesOf(stabilities, identifier))));
        return tenantStabilityByIdentifier;
    }

    // The stability of each update on one device: of its latest install of it. No entry = never rated there.
    public Map<String, OsUpdateStabilityResponse> findDeviceStabilities(String machineId,
                                                                        Collection<String> identifiers) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdateStability> stabilities = osUpdateStabilityRepository
                .findByTenantIdAndMachineIdAndIdentifiersIn(tenantId, machineId, identifiers);
        Map<String, OsUpdateStabilityResponse> stabilityByIdentifier = new HashMap<>();
        for (String identifier : identifiers) {
            findLatest(stabilities, identifier)
                    .map(osUpdateResponseMapper::toStabilityResponse)
                    .ifPresent(latest -> stabilityByIdentifier.put(identifier, latest));
        }
        return stabilityByIdentifier;
    }

    private static Optional<OsUpdateStability> findLatest(List<OsUpdateStability> stabilities, String identifier) {
        return stabilitiesOf(stabilities, identifier).stream()
                .max(Comparator.comparing(OsUpdateStability::getInstalledAt));
    }

    private static List<OsUpdateStability> stabilitiesOf(List<OsUpdateStability> stabilities, String identifier) {
        return stabilities.stream()
                .filter(stability -> stability.getIdentifiers().contains(identifier))
                .toList();
    }

    private OsUpdateTenantStability toTenantStability(List<OsUpdateStability> stabilities) {
        if (stabilities.isEmpty()) {
            return OsUpdateTenantStability.NONE;
        }
        List<Double> scores = stabilities.stream()
                .map(OsUpdateStability::getScore)
                .filter(Objects::nonNull)
                .sorted()
                .toList();
        int worseDeviceCount = countWorse(scores);
        int blueScreens = countBlueScreens(stabilities);
        double expectedBlueScreens = countExpectedBlueScreens(stabilities);
        return OsUpdateTenantStability.builder()
                .ratedDeviceCount(scores.size())
                .collectingDeviceCount(countCollecting(stabilities))
                .medianScore(median(scores))
                .worseDeviceCount(worseDeviceCount)
                .blueScreens(blueScreens)
                .expectedBlueScreens(roundToTenth(expectedBlueScreens))
                .problem(isProblem(scores.size(), worseDeviceCount, blueScreens, expectedBlueScreens))
                .build();
    }

    private static int countCollecting(List<OsUpdateStability> stabilities) {
        long collecting = stabilities.stream()
                .filter(stability -> stability.getStatus() == OsUpdateStabilityStatus.COLLECTING)
                .count();
        return Math.toIntExact(collecting);
    }

    private int countWorse(List<Double> scores) {
        double worseThanScore = osUpdateStabilityProperties.getWorseThanScore();
        long worse = scores.stream()
                .filter(score -> score < worseThanScore)
                .count();
        return Math.toIntExact(worse);
    }

    private static Double median(List<Double> sortedScores) {
        int count = sortedScores.size();
        if (count == 0) {
            return null;
        }
        int middle = count / 2;
        if (count % 2 == 1) {
            return sortedScores.get(middle);
        }
        return roundToTenth((sortedScores.get(middle - 1) + sortedScores.get(middle)) / 2);
    }

    private static int countBlueScreens(List<OsUpdateStability> stabilities) {
        return stabilities.stream()
                .map(OsUpdateStability::getAfterInstall)
                .filter(Objects::nonNull)
                .map(OsStabilityFailures::getBlueScreens)
                .filter(Objects::nonNull)
                .mapToInt(Integer::intValue)
                .sum();
    }

    // The blue screens the same devices usually have in the same time after the install.
    private static double countExpectedBlueScreens(List<OsUpdateStability> stabilities) {
        return stabilities.stream()
                .mapToDouble(OsUpdateStabilityService::expectedBlueScreens)
                .sum();
    }

    private static double expectedBlueScreens(OsUpdateStability stability) {
        OsStabilityBaseline baseline = stability.getBaseline();
        OsStabilityFailures afterInstall = stability.getAfterInstall();
        if (baseline == null || afterInstall == null || baseline.getBlueScreensPerDay() == null) {
            return 0;
        }
        return baseline.getBlueScreensPerDay() * afterInstall.getDays();
    }

    private static boolean isProblem(int ratedDeviceCount, int worseDeviceCount, int blueScreens,
                                     double expectedBlueScreens) {
        boolean manyGotWorse = worseDeviceCount >= PROBLEM_MIN_WORSE_DEVICES
                && worseDeviceCount >= ratedDeviceCount * PROBLEM_WORSE_SHARE;
        boolean blueScreensBeyondChance = blueScreens >= PROBLEM_MIN_BLUE_SCREENS
                && chanceOfAtLeast(blueScreens, expectedBlueScreens) < PROBLEM_CHANCE;
        return manyGotWorse || blueScreensBeyondChance;
    }

    // Poisson: the chance of `count` or more failures when `expected` is the usual number.
    private static double chanceOfAtLeast(int count, double expected) {
        double chanceOfFewer = 0;
        double chanceOfExactly = Math.exp(-expected);
        for (int failures = 0; failures < count; failures++) {
            chanceOfFewer += chanceOfExactly;
            chanceOfExactly = chanceOfExactly * expected / (failures + 1);
        }
        return Math.max(0, 1 - chanceOfFewer);
    }

    private static double roundToTenth(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
