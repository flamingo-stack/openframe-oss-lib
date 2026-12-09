package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.DeviceOsReportMetrics;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.repository.rmm.osupdate.DeviceOsPendingUpdateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DeviceOsPendingUpdateService {

    private static final Set<OsUpdateInstallResult> FAILED_RESULTS =
            EnumSet.of(OsUpdateInstallResult.FAILED, OsUpdateInstallResult.ABORTED);

    private final DeviceOsPendingUpdateRepository deviceOsPendingUpdateRepository;
    private final DeviceOsReportMetrics deviceOsReportMetrics;

    // The report is the device's whole list: what it no longer names is gone, what it names again keeps its
    // discoveredAt. Returns the device's pending updates as they are stored now.
    public List<DeviceOsPendingUpdate> replacePendingUpdates(Machine machine,
                                                             List<DeviceOsPendingUpdate> reportedPendingUpdates,
                                                             List<DeviceOsUpdateHistoryEntry> reportedHistoryEntries) {
        Map<String, DeviceOsUpdateHistoryEntry> latestInstallByIdentifier =
                toLatestInstallByIdentifier(reportedHistoryEntries);
        List<DeviceOsPendingUpdate> storedPendingUpdates =
                deviceOsPendingUpdateRepository.findByTenantIdAndMachineIdOrderByDiscoveredAtDescIdentifierAsc(
                        machine.getTenantId(), machine.getMachineId());

        List<DeviceOsPendingUpdate> noLongerReported = findNoLongerReported(storedPendingUpdates, reportedPendingUpdates);
        List<DeviceOsPendingUpdate> pendingUpdates =
                continueStored(storedPendingUpdates, reportedPendingUpdates, latestInstallByIdentifier);
        List<DeviceOsPendingUpdate> newOrChanged = findNewOrChanged(storedPendingUpdates, pendingUpdates);

        long added = newOrChanged.stream().filter(pendingUpdate -> pendingUpdate.getId() == null).count();
        long changed = newOrChanged.size() - added;

        deviceOsPendingUpdateRepository.deleteAll(noLongerReported);
        deviceOsPendingUpdateRepository.saveAll(newOrChanged);
        deviceOsReportMetrics.recordPendingUpdatesWritten(added, changed, noLongerReported.size());
        return pendingUpdates;
    }

    public List<DeviceOsPendingUpdate> listPendingUpdates(Machine machine) {
        return deviceOsPendingUpdateRepository.findByTenantIdAndMachineIdOrderByDiscoveredAtDescIdentifierAsc(
                machine.getTenantId(), machine.getMachineId());
    }

    private static List<DeviceOsPendingUpdate> findNoLongerReported(List<DeviceOsPendingUpdate> storedPendingUpdates,
                                                                    List<DeviceOsPendingUpdate> reportedPendingUpdates) {
        Set<String> reportedIdentifiers = reportedPendingUpdates.stream()
                .map(DeviceOsPendingUpdate::getIdentifier)
                .collect(Collectors.toSet());
        return storedPendingUpdates.stream()
                .filter(storedPendingUpdate -> !reportedIdentifiers.contains(storedPendingUpdate.getIdentifier()))
                .toList();
    }

    private static List<DeviceOsPendingUpdate> continueStored(
            List<DeviceOsPendingUpdate> storedPendingUpdates, List<DeviceOsPendingUpdate> reportedPendingUpdates,
            Map<String, DeviceOsUpdateHistoryEntry> latestInstallByIdentifier) {
        Map<String, DeviceOsPendingUpdate> storedByIdentifier = toByIdentifier(storedPendingUpdates);
        return reportedPendingUpdates.stream()
                .map(reportedPendingUpdate -> continueStored(
                        reportedPendingUpdate, storedByIdentifier.get(reportedPendingUpdate.getIdentifier()),
                        latestInstallByIdentifier.get(reportedPendingUpdate.getIdentifier())))
                .toList();
    }

    private static List<DeviceOsPendingUpdate> findNewOrChanged(List<DeviceOsPendingUpdate> storedPendingUpdates,
                                                                List<DeviceOsPendingUpdate> pendingUpdates) {
        Map<String, DeviceOsPendingUpdate> storedByIdentifier = toByIdentifier(storedPendingUpdates);
        return pendingUpdates.stream()
                .filter(pendingUpdate -> !pendingUpdate.equals(storedByIdentifier.get(pendingUpdate.getIdentifier())))
                .toList();
    }

    private static Map<String, DeviceOsPendingUpdate> toByIdentifier(List<DeviceOsPendingUpdate> pendingUpdates) {
        return pendingUpdates.stream()
                .collect(Collectors.toMap(DeviceOsPendingUpdate::getIdentifier, Function.identity()));
    }

    // An update the device already had pending stays the same document with the same discoveredAt.
    private static DeviceOsPendingUpdate continueStored(DeviceOsPendingUpdate reportedPendingUpdate,
                                                        DeviceOsPendingUpdate storedPendingUpdate,
                                                        DeviceOsUpdateHistoryEntry latestInstall) {
        Instant storedLastInstallFailedAt =
                storedPendingUpdate == null ? null : storedPendingUpdate.getLastInstallFailedAt();
        Instant lastInstallFailedAt = toLastInstallFailedAt(latestInstall, storedLastInstallFailedAt);
        reportedPendingUpdate.setLastInstallFailedAt(lastInstallFailedAt);
        if (storedPendingUpdate == null) {
            return reportedPendingUpdate;
        }
        reportedPendingUpdate.setId(storedPendingUpdate.getId());
        reportedPendingUpdate.setDiscoveredAt(storedPendingUpdate.getDiscoveredAt());
        return reportedPendingUpdate;
    }

    // WARNING: a report may carry a shorter history than the one before: without a later install in it the stored
    // failure stays.
    private static Instant toLastInstallFailedAt(DeviceOsUpdateHistoryEntry latestInstall,
                                                 Instant storedLastInstallFailedAt) {
        boolean laterInstallReported = latestInstall != null
                && (storedLastInstallFailedAt == null
                || !latestInstall.getInstalledAt().isBefore(storedLastInstallFailedAt));
        if (!laterInstallReported) {
            return storedLastInstallFailedAt;
        }
        return isFailed(latestInstall) ? latestInstall.getInstalledAt() : null;
    }

    // WARNING: of a failure and another result at the same moment the other result is the latest.
    private static Map<String, DeviceOsUpdateHistoryEntry> toLatestInstallByIdentifier(
            List<DeviceOsUpdateHistoryEntry> reportedHistoryEntries) {
        Comparator<DeviceOsUpdateHistoryEntry> latestLast = Comparator
                .comparing(DeviceOsUpdateHistoryEntry::getInstalledAt)
                .thenComparing(historyEntry -> !isFailed(historyEntry));
        return reportedHistoryEntries.stream()
                .filter(historyEntry -> historyEntry.getOperation() == OsUpdateOperation.INSTALL)
                .collect(Collectors.toMap(DeviceOsUpdateHistoryEntry::getIdentifier, Function.identity(),
                        BinaryOperator.maxBy(latestLast)));
    }

    private static boolean isFailed(DeviceOsUpdateHistoryEntry historyEntry) {
        return FAILED_RESULTS.contains(historyEntry.getResult());
    }
}
