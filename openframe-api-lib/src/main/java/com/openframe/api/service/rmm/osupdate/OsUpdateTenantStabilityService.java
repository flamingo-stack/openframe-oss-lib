package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstalledTogether;
import com.openframe.api.dto.rmm.osupdate.OsUpdateProblemCause;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary.DeviceCounts;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary.InstalledTogether;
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
    private static final Comparator<InstalledTogether> MOST_DEVICES_FIRST = Comparator
            .comparingInt((InstalledTogether together) -> together.getDevices().getDeviceCount()).reversed()
            .thenComparing(InstalledTogether::getIdentifier);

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
        Instant now = Instant.now();

        Map<String, OsUpdateStabilitySummary> summaryByIdentifier = summarize(tenantId, identifiers, now);
        List<String> togetherIdentifiers = findTogetherIdentifiers(identifiers, summaryByIdentifier);
        summaryByIdentifier.putAll(summarize(tenantId, togetherIdentifiers, now));

        Map<String, OsUpdateTenantStability> tenantStabilityByIdentifier = new HashMap<>();
        for (String identifier : identifiers) {
            OsUpdateTenantStability tenantStability = toTenantStability(identifier, summaryByIdentifier);
            tenantStabilityByIdentifier.put(identifier, tenantStability);
        }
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

    private Map<String, OsUpdateStabilitySummary> summarize(String tenantId, Collection<String> identifiers,
                                                            Instant now) {
        if (identifiers.isEmpty()) {
            return new HashMap<>();
        }
        double worseThanScore = osUpdateStabilityProperties.getWorseThanScore();
        return osUpdateStabilityRepository.summarize(tenantId, identifiers, worseThanScore, now).stream()
                .collect(Collectors.toMap(OsUpdateStabilitySummary::getIdentifier, Function.identity(),
                        (first, second) -> first, HashMap::new));
    }

    // The updates shown as installed together that are not on the page: summarized for their titles and to tell
    // them apart from the page's ones.
    private static List<String> findTogetherIdentifiers(Collection<String> identifiers,
                                                        Map<String, OsUpdateStabilitySummary> summaryByIdentifier) {
        return summaryByIdentifier.values().stream()
                .flatMap(summary -> findMostInstalledTogether(summary).stream())
                .map(InstalledTogether::getIdentifier)
                .filter(togetherIdentifier -> !identifiers.contains(togetherIdentifier))
                .distinct()
                .toList();
    }

    private static List<InstalledTogether> findMostInstalledTogether(OsUpdateStabilitySummary summary) {
        return summary.getInstalledTogether().stream()
                .sorted(MOST_DEVICES_FIRST)
                .limit(INSTALLED_TOGETHER_LIMIT)
                .toList();
    }

    private OsUpdateTenantStability toTenantStability(String identifier,
                                                      Map<String, OsUpdateStabilitySummary> summaryByIdentifier) {
        OsUpdateStabilitySummary summary = summaryByIdentifier.get(identifier);
        if (summary == null) {
            return OsUpdateTenantStability.NONE;
        }
        DeviceCounts devices = summary.getDevices();
        List<InstalledTogether> mostInstalledTogether = findMostInstalledTogether(summary);
        Optional<OsUpdateProblemCause> problemCause =
                findProblemCause(summary, mostInstalledTogether, summaryByIdentifier);
        return OsUpdateTenantStability.builder()
                .ratedDeviceCount(devices.getRatedDeviceCount())
                .collectingDeviceCount(summary.getCollectingDeviceCount())
                .medianScore(roundToTenth(summary.getMedianScore()))
                .worseDeviceCount(devices.getWorseDeviceCount())
                .blueScreenDeviceCount(devices.getBlueScreenDeviceCount())
                .expectedBlueScreenDeviceCount(roundToTenth(devices.getExpectedBlueScreenDeviceCount()))
                .problem(problemCause.isPresent())
                .problemCause(problemCause.orElse(null))
                .installedTogether(toInstalledTogether(devices, mostInstalledTogether, summaryByIdentifier))
                .build();
    }

    private static List<OsUpdateInstalledTogether> toInstalledTogether(
            DeviceCounts devices, List<InstalledTogether> mostInstalledTogether,
            Map<String, OsUpdateStabilitySummary> summaryByIdentifier) {
        double deviceCount = devices.getDeviceCount();
        return mostInstalledTogether.stream()
                .map(together -> OsUpdateInstalledTogether.builder()
                        .identifier(together.getIdentifier())
                        .title(findTitle(summaryByIdentifier, together.getIdentifier()))
                        .share(together.getDevices().getDeviceCount() / deviceCount)
                        .build())
                .toList();
    }

    private static String findTitle(Map<String, OsUpdateStabilitySummary> summaryByIdentifier, String identifier) {
        OsUpdateStabilitySummary summary = summaryByIdentifier.get(identifier);
        return summary == null ? null : summary.getTitle();
    }

    // Empty = no problem, or an update usually installed together with this one is to blame instead.
    private Optional<OsUpdateProblemCause> findProblemCause(
            OsUpdateStabilitySummary summary, List<InstalledTogether> mostInstalledTogether,
            Map<String, OsUpdateStabilitySummary> summaryByIdentifier) {
        if (!osUpdateRatingStatistics.isProblem(summary.getDevices())) {
            return Optional.empty();
        }
        List<Separation> separations =
                separateFromUsuallyTogether(summary, mostInstalledTogether, summaryByIdentifier);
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

    private List<Separation> separateFromUsuallyTogether(
            OsUpdateStabilitySummary summary, List<InstalledTogether> mostInstalledTogether,
            Map<String, OsUpdateStabilitySummary> summaryByIdentifier) {
        double usualShare = osUpdateStabilityProperties.getUsuallyInstalledTogetherShare();
        double deviceCount = summary.getDevices().getDeviceCount();
        return mostInstalledTogether.stream()
                .filter(together -> together.getDevices().getDeviceCount() / deviceCount >= usualShare)
                .map(together -> separate(summary, together, summaryByIdentifier.get(together.getIdentifier())))
                .toList();
    }

    // This update's devices without the other one, against the other one's devices without this one.
    private Separation separate(OsUpdateStabilitySummary summary, InstalledTogether other,
                                OsUpdateStabilitySummary otherSummary) {
        DeviceCounts withoutOther = osUpdateRatingStatistics.countWithout(summary.getDevices(), other.getDevices());
        if (!osUpdateRatingStatistics.hasEnoughRated(withoutOther)) {
            return Separation.NOT_SEPARABLE;
        }
        if (osUpdateRatingStatistics.isProblem(withoutOther)) {
            return Separation.THIS_UPDATE;
        }
        if (otherSummary == null) {
            return Separation.NOT_SEPARABLE;
        }
        DeviceCounts withThis = findDevicesInstalledTogether(otherSummary, summary.getIdentifier());
        DeviceCounts otherWithoutThis = osUpdateRatingStatistics.countWithout(otherSummary.getDevices(), withThis);
        if (osUpdateRatingStatistics.hasEnoughRated(otherWithoutThis)
                && osUpdateRatingStatistics.isProblem(otherWithoutThis)) {
            return Separation.OTHER_UPDATE;
        }
        return Separation.NOT_SEPARABLE;
    }

    // Null = no device of the summary installed that update together with it.
    private static DeviceCounts findDevicesInstalledTogether(OsUpdateStabilitySummary summary, String identifier) {
        return summary.getInstalledTogether().stream()
                .filter(together -> identifier.equals(together.getIdentifier()))
                .map(InstalledTogether::getDevices)
                .findFirst()
                .orElse(null);
    }

    private static Double roundToTenth(Double value) {
        return value == null ? null : Math.round(value * 10) / 10.0;
    }

    private enum Separation {
        THIS_UPDATE,
        OTHER_UPDATE,
        NOT_SEPARABLE
    }
}
