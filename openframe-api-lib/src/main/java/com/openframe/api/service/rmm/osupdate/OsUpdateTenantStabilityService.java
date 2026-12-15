package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstalledTogether;
import com.openframe.api.dto.rmm.osupdate.OsUpdateProblemCause;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceInstalls;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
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
import java.util.Optional;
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
    private final OsUpdateRatingStatistics osUpdateRatingStatistics;

    // The stability of each update across the devices that installed it, each device by its latest install of it.
    // An update no device rated has NONE.
    public Map<String, OsUpdateTenantStability> findTenantStabilities(Collection<String> identifiers) {
        Timer.Sample started = osUpdateTenantStabilityMetrics.start();
        String tenantId = tenantIdProvider.getTenantId();

        Map<String, OsUpdateDeviceInstalls> installsByIdentifier = findLatestInstalls(tenantId, identifiers);
        Map<String, Map<String, Double>> togetherSharesByIdentifier =
                findTogetherSharesByIdentifier(identifiers, installsByIdentifier);

        List<String> togetherIdentifiers = findTogetherIdentifiers(identifiers, togetherSharesByIdentifier);
        installsByIdentifier.putAll(findLatestInstalls(tenantId, togetherIdentifiers));

        Map<String, OsUpdateTenantStability> tenantStabilityByIdentifier =
                toTenantStabilities(identifiers, togetherSharesByIdentifier, installsByIdentifier);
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

    private Map<String, OsUpdateDeviceInstalls> findLatestInstalls(String tenantId, Collection<String> identifiers) {
        if (identifiers.isEmpty()) {
            return new HashMap<>();
        }
        return osUpdateStabilityRepository.findLatestInstallsByIdentifier(tenantId, identifiers).stream()
                .collect(Collectors.toMap(OsUpdateDeviceInstalls::getIdentifier, Function.identity(),
                        (first, second) -> first, HashMap::new));
    }

    private static List<OsUpdateStability> devicesOf(Map<String, OsUpdateDeviceInstalls> installsByIdentifier,
                                                     String identifier) {
        OsUpdateDeviceInstalls installs = installsByIdentifier.get(identifier);
        return installs == null ? List.of() : installs.getDevices();
    }

    private static Map<String, Map<String, Double>> findTogetherSharesByIdentifier(
            Collection<String> identifiers, Map<String, OsUpdateDeviceInstalls> installsByIdentifier) {
        Map<String, Map<String, Double>> togetherSharesByIdentifier = new HashMap<>();
        for (String identifier : identifiers) {
            List<OsUpdateStability> devices = devicesOf(installsByIdentifier, identifier);
            togetherSharesByIdentifier.put(identifier, findTogetherShares(devices));
        }
        return togetherSharesByIdentifier;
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

    // Not on the page: loaded for their titles and to tell them apart from the page's ones.
    private static List<String> findTogetherIdentifiers(Collection<String> identifiers,
                                                        Map<String, Map<String, Double>> togetherSharesByIdentifier) {
        return togetherSharesByIdentifier.values().stream()
                .flatMap(togetherShares -> togetherShares.keySet().stream())
                .filter(togetherIdentifier -> !identifiers.contains(togetherIdentifier))
                .distinct()
                .toList();
    }

    private Map<String, OsUpdateTenantStability> toTenantStabilities(
            Collection<String> identifiers, Map<String, Map<String, Double>> togetherSharesByIdentifier,
            Map<String, OsUpdateDeviceInstalls> installsByIdentifier) {
        Instant now = Instant.now();
        Map<String, OsUpdateTenantStability> tenantStabilityByIdentifier = new HashMap<>();
        for (String identifier : identifiers) {
            Map<String, Double> togetherShares = togetherSharesByIdentifier.get(identifier);
            OsUpdateTenantStability tenantStability =
                    toTenantStability(identifier, togetherShares, installsByIdentifier, now);
            tenantStabilityByIdentifier.put(identifier, tenantStability);
        }
        return tenantStabilityByIdentifier;
    }

    private OsUpdateTenantStability toTenantStability(String identifier, Map<String, Double> togetherShares,
                                                      Map<String, OsUpdateDeviceInstalls> installsByIdentifier,
                                                      Instant now) {
        List<OsUpdateStability> devices = devicesOf(installsByIdentifier, identifier);
        if (devices.isEmpty()) {
            return OsUpdateTenantStability.NONE;
        }
        List<Double> scores = osUpdateRatingStatistics.findSortedScores(devices);
        double expectedBlueScreenDeviceCount = osUpdateRatingStatistics.countExpectedBlueScreenDevices(devices);
        Optional<OsUpdateProblemCause> problemCause =
                findProblemCause(identifier, devices, togetherShares, installsByIdentifier);
        return OsUpdateTenantStability.builder()
                .ratedDeviceCount(scores.size())
                .collectingDeviceCount(osUpdateRatingStatistics.countCollecting(devices, now))
                .medianScore(osUpdateRatingStatistics.findMedian(scores))
                .worseDeviceCount(osUpdateRatingStatistics.countWorse(scores))
                .blueScreenDeviceCount(osUpdateRatingStatistics.countBlueScreenDevices(devices))
                .expectedBlueScreenDeviceCount(Math.round(expectedBlueScreenDeviceCount * 10) / 10.0)
                .problem(problemCause.isPresent())
                .problemCause(problemCause.orElse(null))
                .installedTogether(toInstalledTogether(togetherShares, installsByIdentifier))
                .build();
    }

    private static List<OsUpdateInstalledTogether> toInstalledTogether(
            Map<String, Double> togetherShares, Map<String, OsUpdateDeviceInstalls> installsByIdentifier) {
        return togetherShares.entrySet().stream()
                .map(togetherShare -> OsUpdateInstalledTogether.builder()
                        .identifier(togetherShare.getKey())
                        .title(findTitle(installsByIdentifier, togetherShare.getKey()))
                        .share(togetherShare.getValue())
                        .build())
                .toList();
    }

    private static String findTitle(Map<String, OsUpdateDeviceInstalls> installsByIdentifier, String identifier) {
        OsUpdateDeviceInstalls installs = installsByIdentifier.get(identifier);
        return installs == null ? null : installs.getTitle();
    }

    // Empty = no problem, or an update usually installed together with this one is to blame instead.
    private Optional<OsUpdateProblemCause> findProblemCause(String identifier, List<OsUpdateStability> devices,
                                                            Map<String, Double> togetherShares,
                                                            Map<String, OsUpdateDeviceInstalls> installsByIdentifier) {
        if (!osUpdateRatingStatistics.isProblem(devices)) {
            return Optional.empty();
        }
        List<Separation> separations = separateFromUsuallyTogether(identifier, togetherShares, installsByIdentifier);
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

    private List<Separation> separateFromUsuallyTogether(String identifier, Map<String, Double> togetherShares,
                                                         Map<String, OsUpdateDeviceInstalls> installsByIdentifier) {
        double usualShare = osUpdateStabilityProperties.getUsuallyInstalledTogetherShare();
        return togetherShares.entrySet().stream()
                .filter(togetherShare -> togetherShare.getValue() >= usualShare)
                .map(togetherShare -> separate(identifier, togetherShare.getKey(), installsByIdentifier))
                .toList();
    }

    // This update's devices without the other one, against the other one's devices without this one.
    private Separation separate(String identifier, String otherIdentifier,
                                Map<String, OsUpdateDeviceInstalls> installsByIdentifier) {
        List<OsUpdateStability> withoutOther =
                installedWithout(devicesOf(installsByIdentifier, identifier), otherIdentifier);
        List<OsUpdateStability> otherWithoutThis =
                installedWithout(devicesOf(installsByIdentifier, otherIdentifier), identifier);
        if (!osUpdateRatingStatistics.hasEnoughRated(withoutOther)) {
            return Separation.NOT_SEPARABLE;
        }
        if (osUpdateRatingStatistics.isProblem(withoutOther)) {
            return Separation.THIS_UPDATE;
        }
        if (osUpdateRatingStatistics.hasEnoughRated(otherWithoutThis)
                && osUpdateRatingStatistics.isProblem(otherWithoutThis)) {
            return Separation.OTHER_UPDATE;
        }
        return Separation.NOT_SEPARABLE;
    }

    private static List<OsUpdateStability> installedWithout(List<OsUpdateStability> devices, String identifier) {
        return devices.stream()
                .filter(device -> !device.getInstalledTogether().contains(identifier))
                .toList();
    }

    private enum Separation {
        THIS_UPDATE,
        OTHER_UPDATE,
        NOT_SEPARABLE
    }
}
