package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.DeviceOsReportMetrics;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class OsUpdateService {

    // Windows names each revision of an update UpdateID:RevisionNumber.
    private static final char REVISION_SEPARATOR = ':';

    private final OsUpdateRepository osUpdateRepository;
    private final OsUpdateClassifier osUpdateClassifier;
    private final StoredOsUpdateRefresher storedOsUpdateRefresher;
    private final DeviceOsReportMetrics deviceOsReportMetrics;

    // An update is described by the first device that reports it. Later reports only fill in what it lacks for
    // its classification, and every report classifies it again by the current rule.
    public void saveReported(List<OsUpdate> reportedOsUpdates) {
        if (reportedOsUpdates.isEmpty()) {
            return;
        }
        Map<String, OsUpdate> storedOsUpdates = findStoredByIdentifier(reportedOsUpdates);
        List<OsUpdate> skippedOsUpdates = findSkipped(reportedOsUpdates, storedOsUpdates);
        List<OsUpdate> refreshedOsUpdates = new ArrayList<>();
        for (OsUpdate reportedOsUpdate : reportedOsUpdates) {
            applyReported(reportedOsUpdate, storedOsUpdates, skippedOsUpdates, refreshedOsUpdates);
        }
        saveRefreshed(refreshedOsUpdates);
    }

    private void applyReported(OsUpdate reportedOsUpdate, Map<String, OsUpdate> storedOsUpdates,
                               List<OsUpdate> skippedOsUpdates, List<OsUpdate> refreshedOsUpdates) {
        OsUpdate storedOsUpdate = storedOsUpdates.get(reportedOsUpdate.getIdentifier());
        if (storedOsUpdate == null) {
            carrySkipOver(reportedOsUpdate, skippedOsUpdates);
            saveUnlessStoredMeanwhile(reportedOsUpdate);
        } else if (!refreshedOsUpdates.contains(storedOsUpdate)
                && storedOsUpdateRefresher.refresh(storedOsUpdate, reportedOsUpdate)) {
            refreshedOsUpdates.add(storedOsUpdate);
        }
    }

    // The updates of one report: one tenant and one platform.
    private Map<String, OsUpdate> findStoredByIdentifier(List<OsUpdate> reportedOsUpdates) {
        OsUpdate anyReportedOsUpdate = reportedOsUpdates.getFirst();
        List<String> reportedIdentifiers = reportedOsUpdates.stream()
                .map(OsUpdate::getIdentifier)
                .toList();
        List<OsUpdate> storedOsUpdates = osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                anyReportedOsUpdate.getTenantId(), anyReportedOsUpdate.getPlatform(), reportedIdentifiers);
        return storedOsUpdates.stream()
                .collect(Collectors.toMap(OsUpdate::getIdentifier, Function.identity()));
    }

    private List<OsUpdate> findSkipped(List<OsUpdate> reportedOsUpdates, Map<String, OsUpdate> storedOsUpdates) {
        boolean newOsUpdateReported = reportedOsUpdates.stream()
                .anyMatch(reportedOsUpdate -> !storedOsUpdates.containsKey(reportedOsUpdate.getIdentifier()));
        if (!newOsUpdateReported) {
            return List.of();
        }
        OsUpdate anyReportedOsUpdate = reportedOsUpdates.getFirst();
        return osUpdateRepository.findByTenantIdAndPlatformAndSkippedAtNotNull(
                anyReportedOsUpdate.getTenantId(), anyReportedOsUpdate.getPlatform());
    }

    // WARNING: a skip holds for every revision of the update (Windows names them UpdateID:RevisionNumber) and for every
    // update of the same KB (Windows publishes one KB under several UpdateIDs, one per edition): a new one that came in
    // without the skip would be installed by the policy.
    private static void carrySkipOver(OsUpdate newOsUpdate, List<OsUpdate> skippedOsUpdates) {
        skippedOsUpdates.stream()
                .filter(skippedOsUpdate -> isSameUpdate(skippedOsUpdate, newOsUpdate))
                .findFirst()
                .ifPresent(skippedOsUpdate -> copySkip(skippedOsUpdate, newOsUpdate));
    }

    private static void copySkip(OsUpdate skippedOsUpdate, OsUpdate newOsUpdate) {
        newOsUpdate.setSkippedAt(skippedOsUpdate.getSkippedAt());
        newOsUpdate.setSkippedBy(skippedOsUpdate.getSkippedBy());
    }

    private static boolean isSameUpdate(OsUpdate skippedOsUpdate, OsUpdate newOsUpdate) {
        return toUpdateId(skippedOsUpdate.getIdentifier()).equals(toUpdateId(newOsUpdate.getIdentifier()))
                || CollectionUtils.containsAny(skippedOsUpdate.getKbArticleIds(), newOsUpdate.getKbArticleIds());
    }

    private static String toUpdateId(String identifier) {
        int revisionSeparator = identifier.indexOf(REVISION_SEPARATOR);
        return revisionSeparator < 0 ? identifier : identifier.substring(0, revisionSeparator);
    }

    private void saveRefreshed(List<OsUpdate> refreshedOsUpdates) {
        if (refreshedOsUpdates.isEmpty()) {
            return;
        }
        osUpdateRepository.saveAll(refreshedOsUpdates);
        refreshedOsUpdates.forEach(refreshedOsUpdate ->
                deviceOsReportMetrics.recordOsUpdateReclassified(refreshedOsUpdate.getPlatform()));
    }
    // One by one: another device of the tenant reporting the same new update must not stop the rest.
    private void saveUnlessStoredMeanwhile(OsUpdate missingOsUpdate) {
        OsUpdateClassification classification = osUpdateClassifier.classify(missingOsUpdate);
        missingOsUpdate.setClassification(classification);
        try {
            osUpdateRepository.save(missingOsUpdate);
            deviceOsReportMetrics.recordOsUpdateSaved(missingOsUpdate.getPlatform());
        } catch (DuplicateKeyException storedMeanwhile) {
            log.debug("OS update {} of tenantId={} was stored by another report meanwhile",
                    missingOsUpdate.getIdentifier(), missingOsUpdate.getTenantId());
        }
    }
}
