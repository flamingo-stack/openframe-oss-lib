package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstalledTogether;
import com.openframe.api.dto.rmm.osupdate.OsUpdateProblemCause;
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
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateTenantStabilityService {

    private static final int INSTALLED_TOGETHER_LIMIT = 5;

    private final OsUpdateStabilityRepository osUpdateStabilityRepository;
    private final OsUpdateStabilityProperties osUpdateStabilityProperties;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;
    private final OsUpdateTenantStabilityMetrics osUpdateTenantStabilityMetrics;

    // The stability of each update across the devices that installed it, each device by its latest install of it.
    // An update no device rated has NONE.
    public Map<String, OsUpdateTenantStability> findTenantStabilities(Collection<String> identifiers) {
        Timer.Sample started = osUpdateTenantStabilityMetrics.start();
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdateStability> stabilities =
                osUpdateStabilityRepository.findSummaryFieldsByTenantIdAndIdentifierIn(tenantId, identifiers);
        Map<String, List<OsUpdateStability>> devicesByIdentifier = new HashMap<>(toLatestPerDevice(stabilities));
        Map<String, Map<String, Double>> togetherSharesByIdentifier = new HashMap<>();
        for (String identifier : identifiers) {
            List<OsUpdateStability> devices = devicesOf(devicesByIdentifier, identifier);
            togetherSharesByIdentifier.put(identifier, findTogetherShares(devices));
        }
        List<OsUpdateStability> togetherStabilities =
                findTogetherStabilities(tenantId, identifiers, togetherSharesByIdentifier);
        devicesByIdentifier.putAll(toLatestPerDevice(togetherStabilities));
        Instant now = Instant.now();
        Map<String, OsUpdateTenantStability> tenantStabilityByIdentifier = new HashMap<>();
        for (String identifier : identifiers) {
            Map<String, Double> togetherShares = togetherSharesByIdentifier.get(identifier);
            OsUpdateTenantStability tenantStability =
                    toTenantStability(identifier, togetherShares, devicesByIdentifier, now);
            tenantStabilityByIdentifier.put(identifier, tenantStability);
        }
        int loadedRecords = stabilities.size() + togetherStabilities.size();
        osUpdateTenantStabilityMetrics.recordComputed(started, loadedRecords);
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

    // By update, the latest stability of each device.
    private static Map<String, List<OsUpdateStability>> toLatestPerDevice(List<OsUpdateStability> stabilities) {
        BinaryOperator<OsUpdateStability> later =
                BinaryOperator.maxBy(Comparator.comparing(OsUpdateStability::getInstalledAt));
        Map<String, Map<String, OsUpdateStability>> latestByMachineByIdentifier = stabilities.stream()
                .collect(Collectors.groupingBy(OsUpdateStability::getIdentifier,
                        Collectors.toMap(OsUpdateStability::getMachineId, Function.identity(), later)));
        return latestByMachineByIdentifier.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> List.copyOf(entry.getValue().values())));
    }

    private static List<OsUpdateStability> devicesOf(Map<String, List<OsUpdateStability>> devicesByIdentifier,
                                                     String identifier) {
        return devicesByIdentifier.getOrDefault(identifier, List.of());
    }

    // The updates most often installed together with this one, by the share of its devices, highest first.
    private static Map<String, Double> findTogetherShares(List<OsUpdateStability> devices) {
        Map<String, Long> deviceCountByTogether = devices.stream()
                .flatMap(device -> device.getInstalledTogether().stream().distinct())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        Comparator<Map.Entry<String, Long>> mostDevicesFirst = Map.Entry.<String, Long>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey());
        double deviceCount = devices.size();
        return deviceCountByTogether.entrySet().stream()
                .sorted(mostDevicesFirst)
                .limit(INSTALLED_TOGETHER_LIMIT)
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue() / deviceCount,
                        (first, second) -> first, LinkedHashMap::new));
    }

    // The installs of the updates installed together with the page's ones, for their titles and to tell them apart.
    private List<OsUpdateStability> findTogetherStabilities(
            String tenantId, Collection<String> identifiers, Map<String, Map<String, Double>> sharesByIdentifier) {
        List<String> togetherIdentifiers = sharesByIdentifier.values().stream()
                .flatMap(togetherShares -> togetherShares.keySet().stream())
                .filter(togetherIdentifier -> !identifiers.contains(togetherIdentifier))
                .distinct()
                .toList();
        if (togetherIdentifiers.isEmpty()) {
            return List.of();
        }
        return osUpdateStabilityRepository.findSummaryFieldsByTenantIdAndIdentifierIn(tenantId, togetherIdentifiers);
    }

    private OsUpdateTenantStability toTenantStability(String identifier, Map<String, Double> togetherShares,
                                                      Map<String, List<OsUpdateStability>> devicesByIdentifier,
                                                      Instant now) {
        List<OsUpdateStability> devices = devicesOf(devicesByIdentifier, identifier);
        if (devices.isEmpty()) {
            return OsUpdateTenantStability.NONE;
        }
        List<Double> scores = sortedScores(devices);
        Optional<OsUpdateProblemCause> problemCause = isProblem(devices)
                ? findProblemCause(identifier, togetherShares, devicesByIdentifier)
                : Optional.empty();
        double expectedBlueScreenDeviceCount = countExpectedBlueScreenDevices(devices);
        return OsUpdateTenantStability.builder()
                .ratedDeviceCount(scores.size())
                .collectingDeviceCount(countCollecting(devices, now))
                .medianScore(median(scores))
                .worseDeviceCount(countWorse(scores))
                .blueScreenDeviceCount(countBlueScreenDevices(devices))
                .expectedBlueScreenDeviceCount(roundToTenth(expectedBlueScreenDeviceCount))
                .problem(problemCause.isPresent())
                .problemCause(problemCause.orElse(null))
                .installedTogether(toInstalledTogether(togetherShares, devicesByIdentifier))
                .build();
    }

    // A COLLECTING device whose window closed went silent: it will never be rated.
    private static int countCollecting(List<OsUpdateStability> devices, Instant now) {
        long collecting = devices.stream()
                .filter(device -> device.getStatus() == OsUpdateStabilityStatus.COLLECTING)
                .filter(device -> device.getClosesAt() == null || device.getClosesAt().isAfter(now))
                .count();
        return Math.toIntExact(collecting);
    }

    private static List<Double> sortedScores(List<OsUpdateStability> devices) {
        return devices.stream()
                .map(OsUpdateStability::getScore)
                .filter(Objects::nonNull)
                .sorted()
                .toList();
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

    private static int countBlueScreenDevices(List<OsUpdateStability> devices) {
        long blueScreenDevices = devices.stream()
                .map(OsUpdateStability::getAfterInstall)
                .filter(Objects::nonNull)
                .map(OsStabilityFailures::getBlueScreens)
                .filter(blueScreens -> blueScreens != null && blueScreens > 0)
                .count();
        return Math.toIntExact(blueScreenDevices);
    }

    // How many of the devices would have a blue screen in the same time at their usual rate.
    private static double countExpectedBlueScreenDevices(List<OsUpdateStability> devices) {
        return devices.stream()
                .mapToDouble(OsUpdateTenantStabilityService::expectedBlueScreens)
                .map(expected -> 1 - Math.exp(-expected))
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

    // problemWorseShare of the rated devices, and at least problemMinDevices, got worse; or at least problemMinDevices
    // had a blue screen, too many to be chance.
    private boolean isProblem(List<OsUpdateStability> devices) {
        int minDevices = osUpdateStabilityProperties.getProblemMinDevices();
        List<Double> scores = sortedScores(devices);
        int worseDeviceCount = countWorse(scores);
        boolean manyGotWorse = worseDeviceCount >= minDevices
                && worseDeviceCount >= scores.size() * osUpdateStabilityProperties.getProblemWorseShare();
        int blueScreenDeviceCount = countBlueScreenDevices(devices);
        double expectedBlueScreenDeviceCount = countExpectedBlueScreenDevices(devices);
        double chance = chanceOfAtLeast(blueScreenDeviceCount, expectedBlueScreenDeviceCount);
        boolean blueScreensBeyondChance = blueScreenDeviceCount >= minDevices
                && chance < osUpdateStabilityProperties.getProblemSignificance();
        return manyGotWorse || blueScreensBeyondChance;
    }

    // Poisson: the chance of `count` or more when `expected` is the usual number.
    private static double chanceOfAtLeast(int count, double expected) {
        double chanceOfFewer = 0;
        double chanceOfExactly = Math.exp(-expected);
        for (int failures = 0; failures < count; failures++) {
            chanceOfFewer += chanceOfExactly;
            chanceOfExactly = chanceOfExactly * expected / (failures + 1);
        }
        return Math.max(0, 1 - chanceOfFewer);
    }

    // Of a problem. Empty = an update usually installed together with this one is to blame instead.
    private Optional<OsUpdateProblemCause> findProblemCause(String identifier, Map<String, Double> togetherShares,
                                                            Map<String, List<OsUpdateStability>> devicesByIdentifier) {
        double usualShare = osUpdateStabilityProperties.getUsuallyInstalledTogetherShare();
        List<Separation> separations = togetherShares.entrySet().stream()
                .filter(togetherShare -> togetherShare.getValue() >= usualShare)
                .map(togetherShare -> separate(identifier, togetherShare.getKey(), devicesByIdentifier))
                .toList();
        if (separations.contains(Separation.OTHER_UPDATE)) {
            return Optional.empty();
        }
        boolean thisUpdateEachTime = separations.stream()
                .allMatch(Separation.THIS_UPDATE::equals);
        OsUpdateProblemCause problemCause = thisUpdateEachTime
                ? OsUpdateProblemCause.THIS_UPDATE
                : OsUpdateProblemCause.INSTALLED_TOGETHER;
        return Optional.of(problemCause);
    }

    // This update's devices without the other one, against the other one's devices without this one.
    private Separation separate(String identifier, String otherIdentifier,
                                Map<String, List<OsUpdateStability>> devicesByIdentifier) {
        List<OsUpdateStability> devices = devicesOf(devicesByIdentifier, identifier);
        List<OsUpdateStability> otherDevices = devicesOf(devicesByIdentifier, otherIdentifier);
        List<OsUpdateStability> withoutOther = installedWithout(devices, otherIdentifier);
        List<OsUpdateStability> otherWithoutThis = installedWithout(otherDevices, identifier);
        boolean enoughWithoutOther = hasEnoughRated(withoutOther);
        if (enoughWithoutOther && isProblem(withoutOther)) {
            return Separation.THIS_UPDATE;
        }
        if (enoughWithoutOther && hasEnoughRated(otherWithoutThis) && isProblem(otherWithoutThis)) {
            return Separation.OTHER_UPDATE;
        }
        return Separation.NOT_SEPARABLE;
    }

    private static List<OsUpdateStability> installedWithout(List<OsUpdateStability> devices, String identifier) {
        return devices.stream()
                .filter(device -> !device.getInstalledTogether().contains(identifier))
                .toList();
    }

    private boolean hasEnoughRated(List<OsUpdateStability> devices) {
        return sortedScores(devices).size() >= osUpdateStabilityProperties.getProblemMinDevices();
    }

    private static List<OsUpdateInstalledTogether> toInstalledTogether(
            Map<String, Double> togetherShares, Map<String, List<OsUpdateStability>> devicesByIdentifier) {
        return togetherShares.entrySet().stream()
                .map(togetherShare -> toInstalledTogether(togetherShare, devicesByIdentifier))
                .toList();
    }

    private static OsUpdateInstalledTogether toInstalledTogether(
            Map.Entry<String, Double> togetherShare, Map<String, List<OsUpdateStability>> devicesByIdentifier) {
        String togetherIdentifier = togetherShare.getKey();
        List<OsUpdateStability> togetherDevices = devicesOf(devicesByIdentifier, togetherIdentifier);
        return OsUpdateInstalledTogether.builder()
                .identifier(togetherIdentifier)
                .title(findTitle(togetherDevices))
                .share(togetherShare.getValue())
                .build();
    }

    private static String findTitle(List<OsUpdateStability> devices) {
        return devices.stream()
                .map(OsUpdateStability::getTitle)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private static double roundToTenth(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private enum Separation {
        THIS_UPDATE,
        OTHER_UPDATE,
        NOT_SEPARABLE
    }
}
