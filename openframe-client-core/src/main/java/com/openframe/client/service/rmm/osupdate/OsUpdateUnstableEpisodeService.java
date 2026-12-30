package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

// A device is unstable from the first install rated below worseThanScore until the installs the owners were told about
// score back up, or until it installs again more than afterInstallDays after them. The owners hear of it once.
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateUnstableEpisodeService {

    private final OsUpdateStabilityRepository osUpdateStabilityRepository;
    private final OsUpdateStabilityProperties osUpdateStabilityProperties;

    // The stabilities of one device rated by one report. Returns the installs to tell the owners about in one
    // notification, oldest first: empty when none is newly unstable or the device already is.
    public List<OsUpdateStability> markUnstable(List<OsUpdateStability> ratedStabilities, Instant at) {
        List<OsUpdateStability> newlyUnstable = findNewlyUnstable(ratedStabilities);
        if (newlyUnstable.isEmpty()) {
            return List.of();
        }
        boolean alreadyUnstable = isAlreadyUnstable(newlyUnstable, ratedStabilities);
        markTold(newlyUnstable, at);
        return alreadyUnstable ? List.of() : toBatch(newlyUnstable);
    }

    private List<OsUpdateStability> findNewlyUnstable(List<OsUpdateStability> ratedStabilities) {
        return ratedStabilities.stream()
                .filter(this::isUnstable)
                .filter(stability -> stability.getUnstableNotifiedAt() == null)
                .toList();
    }

    private boolean isUnstable(OsUpdateStability stability) {
        Double score = stability.getScore();
        return score != null && score < osUpdateStabilityProperties.getWorseThanScore();
    }

    // A told install still unstable, from afterInstallDays before the first new one: its score as this report rated it
    // when it did.
    private boolean isAlreadyUnstable(List<OsUpdateStability> newlyUnstable, List<OsUpdateStability> ratedStabilities) {
        Map<String, OsUpdateStability> ratedById = ratedStabilities.stream()
                .filter(stability -> stability.getId() != null)
                .collect(Collectors.toMap(OsUpdateStability::getId, Function.identity()));
        return findTold(newlyUnstable).stream()
                .map(told -> ratedById.getOrDefault(told.getId(), told))
                .anyMatch(this::isUnstable);
    }

    private List<OsUpdateStability> findTold(List<OsUpdateStability> newlyUnstable) {
        OsUpdateStability first = newlyUnstable.stream()
                .min(Comparator.comparing(OsUpdateStability::getInstalledAt))
                .orElseThrow();
        Duration afterInstall = Duration.ofDays(osUpdateStabilityProperties.getAfterInstallDays());
        Instant toldSince = first.getInstalledAt().minus(afterInstall);
        return osUpdateStabilityRepository
                .findByTenantIdAndMachineIdAndUnstableNotifiedAtIsNotNullAndInstalledAtAfter(
                        first.getTenantId(), first.getMachineId(), toldSince);
    }

    // WARNING: marked and saved before the notification goes out: the versioned save lets only one of two concurrent
    // reports of the device tell the owners. Telling first would send it twice. Installs rated unstable while the
    // device already is are marked too, so they are never told later.
    private void markTold(List<OsUpdateStability> newlyUnstable, Instant at) {
        newlyUnstable.forEach(stability -> stability.setUnstableNotifiedAt(at));
        osUpdateStabilityRepository.saveAll(newlyUnstable);
    }

    // Installed together they went in with one restart: one notification names them oldest first.
    private static List<OsUpdateStability> toBatch(List<OsUpdateStability> newlyUnstable) {
        return newlyUnstable.stream()
                .sorted(Comparator.comparing(OsUpdateStability::getInstalledAt)
                        .thenComparing(OsUpdateStability::getIdentifier))
                .toList();
    }
}
