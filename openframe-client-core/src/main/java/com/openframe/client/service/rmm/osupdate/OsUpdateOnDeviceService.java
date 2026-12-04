package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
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
public class OsUpdateOnDeviceService {

    private static final Set<OsUpdateInstallResult> SUCCEEDED_RESULTS =
            EnumSet.of(OsUpdateInstallResult.SUCCEEDED, OsUpdateInstallResult.SUCCEEDED_WITH_ERRORS);

    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;

    // pendingUpdates: the device's pending updates as they are stored now.
    // WARNING: an installed update stays until its retention ends, whatever the later reports name: a report may
    // carry a shorter history than the one before.
    public void replaceOsUpdateOnDevices(Machine machine, DeviceOsState deviceOsState,
                                       List<DeviceOsPendingUpdate> pendingUpdates,
                                       List<DeviceOsUpdateHistoryEntry> reportedHistoryEntries) {
        String tenantId = machine.getTenantId();
        String machineId = machine.getMachineId();
        List<OsUpdateOnDevice> storedOsUpdateOnDevices =
                osUpdateOnDeviceRepository.findByTenantIdAndMachineId(tenantId, machineId);
        Map<String, OsUpdateOnDevice> storedByIdentifier = storedOsUpdateOnDevices.stream()
                .collect(Collectors.toMap(OsUpdateOnDevice::getIdentifier, Function.identity()));
        Map<String, DeviceOsPendingUpdate> pendingByIdentifier = toPendingByIdentifier(deviceOsState, pendingUpdates);
        List<DeviceOsUpdateHistoryEntry> retainedHistoryEntries =
                deviceOsUpdateHistoryService.findWithinRetention(reportedHistoryEntries);
        Map<String, DeviceOsUpdateHistoryEntry> latestSucceededByIdentifier =
                toLatestByIdentifier(retainedHistoryEntries, OsUpdateOnDeviceService::isSucceeded);
        Map<String, DeviceOsUpdateHistoryEntry> latestInstallByIdentifier =
                toLatestByIdentifier(reportedHistoryEntries, OsUpdateOnDeviceService::isInstall);

        Set<String> identifiers = new LinkedHashSet<>(storedByIdentifier.keySet());
        identifiers.addAll(pendingByIdentifier.keySet());
        identifiers.addAll(latestSucceededByIdentifier.keySet());
        List<OsUpdateOnDevice> osUpdateOnDevices = new ArrayList<>();
        for (String identifier : identifiers) {
            OsUpdateOnDevice storedOsUpdateOnDevice = storedByIdentifier.get(identifier);
            DeviceOsPendingUpdate pendingUpdate = pendingByIdentifier.get(identifier);
            DeviceOsUpdateHistoryEntry latestSucceeded = latestSucceededByIdentifier.get(identifier);
            DeviceOsUpdateHistoryEntry latestInstall = latestInstallByIdentifier.get(identifier);
            Instant installedAt = toInstalledAt(latestSucceeded, storedOsUpdateOnDevice);
            boolean pendingOrInstalled = pendingUpdate != null || installedAt != null;
            if (pendingOrInstalled) {
                OsUpdateOnDevice osUpdateOnDevice = toOsUpdateOnDevice(machine, deviceOsState, identifier,
                        storedOsUpdateOnDevice, pendingUpdate, installedAt, latestInstall);
                osUpdateOnDevices.add(osUpdateOnDevice);
            }
        }

        Set<String> listedIdentifiers = osUpdateOnDevices.stream()
                .map(OsUpdateOnDevice::getIdentifier)
                .collect(Collectors.toSet());
        List<OsUpdateOnDevice> noLongerListed = storedOsUpdateOnDevices.stream()
                .filter(storedOsUpdateOnDevice -> !listedIdentifiers.contains(storedOsUpdateOnDevice.getIdentifier()))
                .toList();
        List<OsUpdateOnDevice> newOrChanged = osUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> !osUpdateOnDevice.equals(storedByIdentifier.get(osUpdateOnDevice.getIdentifier())))
                .toList();

        osUpdateOnDeviceRepository.deleteAll(noLongerListed);
        osUpdateOnDeviceRepository.saveAll(newOrChanged);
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

    private static boolean isInstall(DeviceOsUpdateHistoryEntry historyEntry) {
        return historyEntry.getOperation() == OsUpdateOperation.INSTALL;
    }

    // WARNING: only for an update that is pending on the device or installed on it (pendingUpdate or installedAt).
    private static OsUpdateOnDevice toOsUpdateOnDevice(Machine machine, DeviceOsState deviceOsState, String identifier,
                                                   OsUpdateOnDevice storedOsUpdateOnDevice,
                                                   DeviceOsPendingUpdate pendingUpdate, Instant installedAt,
                                                   DeviceOsUpdateHistoryEntry latestInstall) {
        String id = storedOsUpdateOnDevice == null ? null : storedOsUpdateOnDevice.getId();
        Instant pendingSince = pendingUpdate == null ? null : pendingUpdate.getDiscoveredAt();
        Instant lastInstallFailedAt = pendingUpdate == null ? null : pendingUpdate.getLastInstallFailedAt();
        String lastInstallErrorCode =
                toLastInstallErrorCode(lastInstallFailedAt, latestInstall, storedOsUpdateOnDevice);
        OsUpdateOnDeviceStatus status = toStatus(pendingUpdate);
        return OsUpdateOnDevice.builder()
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
                                         OsUpdateOnDevice storedOsUpdateOnDevice) {
        Instant storedInstalledAt = storedOsUpdateOnDevice == null ? null : storedOsUpdateOnDevice.getInstalledAt();
        boolean laterReported = latestSucceeded != null
                && (storedInstalledAt == null || !latestSucceeded.getInstalledAt().isBefore(storedInstalledAt));
        if (!laterReported) {
            return storedInstalledAt;
        }
        return latestSucceeded.getOperation() == OsUpdateOperation.INSTALL ? latestSucceeded.getInstalledAt() : null;
    }

    // lastInstallFailedAt is the time of the device's latest install when that install failed.
    // WARNING: the failed install may be missing from this report: then the code stored with the same failure stays.
    private static String toLastInstallErrorCode(Instant lastInstallFailedAt,
                                                 DeviceOsUpdateHistoryEntry latestInstall,
                                                 OsUpdateOnDevice storedOsUpdateOnDevice) {
        if (lastInstallFailedAt == null) {
            return null;
        }
        if (latestInstall != null && lastInstallFailedAt.equals(latestInstall.getInstalledAt())) {
            return latestInstall.getErrorCode();
        }
        boolean sameFailureStored = storedOsUpdateOnDevice != null
                && lastInstallFailedAt.equals(storedOsUpdateOnDevice.getLastInstallFailedAt());
        return sameFailureStored ? storedOsUpdateOnDevice.getLastInstallErrorCode() : null;
    }

    private static OsUpdateOnDeviceStatus toStatus(DeviceOsPendingUpdate pendingUpdate) {
        if (pendingUpdate == null) {
            return OsUpdateOnDeviceStatus.INSTALLED;
        }
        if (pendingUpdate.getLastInstallFailedAt() != null) {
            return OsUpdateOnDeviceStatus.FAILED;
        }
        boolean rebootRequired = Boolean.TRUE.equals(pendingUpdate.getRebootRequired());
        return rebootRequired ? OsUpdateOnDeviceStatus.RESTART_PENDING : OsUpdateOnDeviceStatus.NOT_INSTALLED;
    }
}
