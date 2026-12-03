package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdateDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OsUpdateDeviceService {

    private static final Set<OsUpdateInstallResult> SUCCEEDED_RESULTS =
            EnumSet.of(OsUpdateInstallResult.SUCCEEDED, OsUpdateInstallResult.SUCCEEDED_WITH_ERRORS);
    private static final Set<OsUpdateInstallResult> FAILED_RESULTS =
            EnumSet.of(OsUpdateInstallResult.FAILED, OsUpdateInstallResult.ABORTED);

    private final OsUpdateDeviceRepository osUpdateDeviceRepository;
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;

    // pendingUpdates: the device's pending updates as they are stored now.
    // WARNING: an installed update stays until its retention ends, whatever the later reports name: a report may
    // carry a shorter history than the one before.
    public void replaceOsUpdateDevices(Machine machine, DeviceOsState deviceOsState,
                                       List<DeviceOsPendingUpdate> pendingUpdates,
                                       List<DeviceOsUpdateHistoryEntry> reportedHistoryEntries) {
        String tenantId = machine.getTenantId();
        String machineId = machine.getMachineId();
        List<OsUpdateDevice> storedOsUpdateDevices =
                osUpdateDeviceRepository.findByTenantIdAndMachineId(tenantId, machineId);
        Map<String, OsUpdateDevice> storedByIdentifier = storedOsUpdateDevices.stream()
                .collect(Collectors.toMap(OsUpdateDevice::getIdentifier, Function.identity()));
        Map<String, DeviceOsPendingUpdate> pendingByIdentifier = toPendingByIdentifier(deviceOsState, pendingUpdates);
        List<DeviceOsUpdateHistoryEntry> retainedHistoryEntries =
                deviceOsUpdateHistoryService.findWithinRetention(reportedHistoryEntries);
        Map<String, DeviceOsUpdateHistoryEntry> latestSucceededByIdentifier =
                toLatestByIdentifier(retainedHistoryEntries, OsUpdateDeviceService::isSucceeded);
        Map<String, DeviceOsUpdateHistoryEntry> latestFailedInstallByIdentifier =
                toLatestByIdentifier(reportedHistoryEntries, OsUpdateDeviceService::isFailedInstall);

        Set<String> identifiers = new LinkedHashSet<>(storedByIdentifier.keySet());
        identifiers.addAll(pendingByIdentifier.keySet());
        identifiers.addAll(latestSucceededByIdentifier.keySet());
        List<OsUpdateDevice> osUpdateDevices = new ArrayList<>();
        for (String identifier : identifiers) {
            OsUpdateDevice storedOsUpdateDevice = storedByIdentifier.get(identifier);
            DeviceOsPendingUpdate pendingUpdate = pendingByIdentifier.get(identifier);
            DeviceOsUpdateHistoryEntry latestSucceeded = latestSucceededByIdentifier.get(identifier);
            DeviceOsUpdateHistoryEntry latestFailedInstall = latestFailedInstallByIdentifier.get(identifier);
            Instant installedAt = toInstalledAt(latestSucceeded, storedOsUpdateDevice);
            boolean pendingOrInstalled = pendingUpdate != null || installedAt != null;
            if (pendingOrInstalled) {
                OsUpdateDevice osUpdateDevice = toOsUpdateDevice(machine, deviceOsState, identifier,
                        storedOsUpdateDevice, pendingUpdate, installedAt, latestFailedInstall);
                osUpdateDevices.add(osUpdateDevice);
            }
        }

        Set<String> listedIdentifiers = osUpdateDevices.stream()
                .map(OsUpdateDevice::getIdentifier)
                .collect(Collectors.toSet());
        List<OsUpdateDevice> noLongerListed = storedOsUpdateDevices.stream()
                .filter(storedOsUpdateDevice -> !listedIdentifiers.contains(storedOsUpdateDevice.getIdentifier()))
                .toList();
        List<OsUpdateDevice> newOrChanged = osUpdateDevices.stream()
                .filter(osUpdateDevice -> !osUpdateDevice.equals(storedByIdentifier.get(osUpdateDevice.getIdentifier())))
                .toList();

        osUpdateDeviceRepository.deleteAll(noLongerListed);
        osUpdateDeviceRepository.saveAll(newOrChanged);
    }

    // WARNING: a device we cannot manage has no pending part here, as in every list and count of pending updates.
    private static Map<String, DeviceOsPendingUpdate> toPendingByIdentifier(DeviceOsState deviceOsState,
                                                                            List<DeviceOsPendingUpdate> pendingUpdates) {
        OsUpdateManageability manageability = deviceOsState.getManageability();
        boolean notManageable = manageability != null
                && manageability.getState() == OsUpdateManageabilityState.NOT_MANAGEABLE;
        if (notManageable) {
            return Map.of();
        }
        return pendingUpdates.stream()
                .collect(Collectors.toMap(DeviceOsPendingUpdate::getIdentifier, Function.identity()));
    }

    // WARNING: of an install and an uninstall at the same moment the install is the latest.
    private static Map<String, DeviceOsUpdateHistoryEntry> toLatestByIdentifier(
            List<DeviceOsUpdateHistoryEntry> historyEntries, Predicate<DeviceOsUpdateHistoryEntry> counted) {
        Comparator<DeviceOsUpdateHistoryEntry> latestLast = Comparator
                .comparing(DeviceOsUpdateHistoryEntry::getInstalledAt)
                .thenComparing(historyEntry -> historyEntry.getOperation() == OsUpdateOperation.INSTALL);
        return historyEntries.stream()
                .filter(counted)
                .collect(Collectors.toMap(DeviceOsUpdateHistoryEntry::getIdentifier, Function.identity(),
                        BinaryOperator.maxBy(latestLast)));
    }

    private static boolean isSucceeded(DeviceOsUpdateHistoryEntry historyEntry) {
        return historyEntry.getOperation() != null && SUCCEEDED_RESULTS.contains(historyEntry.getResult());
    }

    private static boolean isFailedInstall(DeviceOsUpdateHistoryEntry historyEntry) {
        return historyEntry.getOperation() == OsUpdateOperation.INSTALL
                && FAILED_RESULTS.contains(historyEntry.getResult());
    }

    // WARNING: only for an update that is pending on the device or installed on it (pendingUpdate or installedAt).
    private static OsUpdateDevice toOsUpdateDevice(Machine machine, DeviceOsState deviceOsState, String identifier,
                                                   OsUpdateDevice storedOsUpdateDevice,
                                                   DeviceOsPendingUpdate pendingUpdate, Instant installedAt,
                                                   DeviceOsUpdateHistoryEntry latestFailedInstall) {
        String id = storedOsUpdateDevice == null ? null : storedOsUpdateDevice.getId();
        Instant pendingSince = pendingUpdate == null ? null : pendingUpdate.getDiscoveredAt();
        Instant lastInstallFailedAt = pendingUpdate == null ? null : pendingUpdate.getLastInstallFailedAt();
        String lastInstallErrorCode =
                toLastInstallErrorCode(lastInstallFailedAt, latestFailedInstall, storedOsUpdateDevice);
        OsUpdateDeviceStatus status = toStatus(pendingUpdate, installedAt);
        return OsUpdateDevice.builder()
                .id(id)
                .tenantId(machine.getTenantId())
                .machineId(machine.getMachineId())
                .organizationId(machine.getOrganizationId())
                .platform(deviceOsState.getPlatform())
                .identifier(identifier)
                .status(status)
                .pendingSince(pendingSince)
                .installedAt(installedAt)
                .lastInstallFailedAt(lastInstallFailedAt)
                .lastInstallErrorCode(lastInstallErrorCode)
                .build();
    }

    // WARNING: a report may carry a shorter history than the one before: without a later successful install or
    // uninstall in it the stored install stays.
    private static Instant toInstalledAt(DeviceOsUpdateHistoryEntry latestSucceeded,
                                         OsUpdateDevice storedOsUpdateDevice) {
        Instant storedInstalledAt = storedOsUpdateDevice == null ? null : storedOsUpdateDevice.getInstalledAt();
        boolean laterReported = latestSucceeded != null
                && (storedInstalledAt == null || !latestSucceeded.getInstalledAt().isBefore(storedInstalledAt));
        if (!laterReported) {
            return storedInstalledAt;
        }
        return latestSucceeded.getOperation() == OsUpdateOperation.INSTALL ? latestSucceeded.getInstalledAt() : null;
    }

    // WARNING: the failed install may be missing from this report: then the code stored with the same failure stays.
    private static String toLastInstallErrorCode(Instant lastInstallFailedAt,
                                                 DeviceOsUpdateHistoryEntry latestFailedInstall,
                                                 OsUpdateDevice storedOsUpdateDevice) {
        if (lastInstallFailedAt == null) {
            return null;
        }
        if (latestFailedInstall != null && lastInstallFailedAt.equals(latestFailedInstall.getInstalledAt())) {
            return latestFailedInstall.getErrorCode();
        }
        boolean sameFailureStored = storedOsUpdateDevice != null
                && lastInstallFailedAt.equals(storedOsUpdateDevice.getLastInstallFailedAt());
        return sameFailureStored ? storedOsUpdateDevice.getLastInstallErrorCode() : null;
    }

    // WARNING: installed and still pending is read as "waits for a restart": the device does not say it per update.
    private static OsUpdateDeviceStatus toStatus(DeviceOsPendingUpdate pendingUpdate, Instant installedAt) {
        if (pendingUpdate == null) {
            return OsUpdateDeviceStatus.INSTALLED;
        }
        if (pendingUpdate.getLastInstallFailedAt() != null) {
            return OsUpdateDeviceStatus.FAILED;
        }
        return installedAt == null ? OsUpdateDeviceStatus.NOT_INSTALLED : OsUpdateDeviceStatus.RESTART_PENDING;
    }
}
