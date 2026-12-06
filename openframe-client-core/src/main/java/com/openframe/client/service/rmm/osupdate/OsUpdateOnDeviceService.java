package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestFailure;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class OsUpdateOnDeviceService {

    // WARNING: counted from the moment the device wrote the command down, not from the moment it was sent: a device
    // that is offline gets the command when it is back.
    private static final Duration INSTALL_ANSWER_TIMEOUT = Duration.ofHours(3);

    private static final Set<OsUpdateOnDeviceStatus> INSTALLABLE_STATUSES =
            EnumSet.of(OsUpdateOnDeviceStatus.NOT_INSTALLED, OsUpdateOnDeviceStatus.FAILED);

    private static final Set<OsUpdateInstallResult> SUCCEEDED_RESULTS =
            EnumSet.of(OsUpdateInstallResult.SUCCEEDED, OsUpdateInstallResult.SUCCEEDED_WITH_ERRORS);

    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    private final TenantIdProvider tenantIdProvider;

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

    // The device wrote the install command down: the updates it names that still wait on the device are installing.
    public void startInstall(String requestId, String machineId) {
        Optional<OsUpdateInstallRequestDevice> acceptedCommand =
                saveCommandStatus(requestId, machineId, OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        acceptedCommand.ifPresent(this::markInstalling);
    }

    // The install command never reached the device: the updates it names stay as they are, with the reason.
    public void failUndelivered(String requestId, String machineId) {
        Optional<OsUpdateInstallRequestDevice> undeliveredCommand =
                saveCommandStatus(requestId, machineId, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED);
        undeliveredCommand.ifPresent(this::markNotDelivered);
    }

    // Returns the number of updates on devices that stopped waiting for the device's answer.
    public int closeUnansweredInstalls() {
        String tenantId = tenantIdProvider.getTenantId();
        Instant oldestWaited = Instant.now().minus(INSTALL_ANSWER_TIMEOUT);
        List<OsUpdateOnDevice> unansweredOsUpdateOnDevices = osUpdateOnDeviceRepository
                .findByTenantIdAndStatusAndInstallingSinceBefore(tenantId, OsUpdateOnDeviceStatus.INSTALLING, oldestWaited);
        for (OsUpdateOnDevice osUpdateOnDevice : unansweredOsUpdateOnDevices) {
            OsUpdateOnDeviceStatus statusBeforeInstall = osUpdateOnDevice.getLastInstallFailedAt() == null
                    ? OsUpdateOnDeviceStatus.NOT_INSTALLED
                    : OsUpdateOnDeviceStatus.FAILED;
            osUpdateOnDevice.setStatus(statusBeforeInstall);
            osUpdateOnDevice.setInstallRequestId(null);
            osUpdateOnDevice.setInstallingSince(null);
            osUpdateOnDevice.setLastInstallRequestFailure(OsUpdateInstallRequestFailure.NO_ANSWER);
        }
        osUpdateOnDeviceRepository.saveAll(unansweredOsUpdateOnDevices);
        return unansweredOsUpdateOnDevices.size();
    }

    // Empty = no such command is stored: nothing to do for its delivery.
    private Optional<OsUpdateInstallRequestDevice> saveCommandStatus(String requestId, String machineId,
                                                                    OsUpdateInstallRequestDeviceStatus status) {
        String tenantId = tenantIdProvider.getTenantId();
        Optional<OsUpdateInstallRequestDevice> sentCommand = osUpdateInstallRequestDeviceRepository
                .findByTenantIdAndRequestIdAndMachineId(tenantId, requestId, machineId);
        if (sentCommand.isEmpty()) {
            log.warn("No OS update install command requestId={} machineId={}, ignoring its delivery {}",
                    requestId, machineId, status);
        }
        return sentCommand.map(osUpdateInstallRequestDevice -> saveWithStatus(osUpdateInstallRequestDevice, status));
    }

    private OsUpdateInstallRequestDevice saveWithStatus(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice,
                                                        OsUpdateInstallRequestDeviceStatus status) {
        osUpdateInstallRequestDevice.setStatus(status);
        return osUpdateInstallRequestDeviceRepository.save(osUpdateInstallRequestDevice);
    }

    private void markInstalling(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice) {
        List<OsUpdateOnDevice> namedOsUpdateOnDevices = findInstallable(osUpdateInstallRequestDevice);
        String requestId = osUpdateInstallRequestDevice.getRequestId();
        Instant installingSince = Instant.now();
        for (OsUpdateOnDevice osUpdateOnDevice : namedOsUpdateOnDevices) {
            osUpdateOnDevice.setStatus(OsUpdateOnDeviceStatus.INSTALLING);
            osUpdateOnDevice.setInstallRequestId(requestId);
            osUpdateOnDevice.setInstallingSince(installingSince);
            osUpdateOnDevice.setLastInstallRequestFailure(null);
        }
        osUpdateOnDeviceRepository.saveAll(namedOsUpdateOnDevices);
    }

    private void markNotDelivered(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice) {
        List<OsUpdateOnDevice> namedOsUpdateOnDevices = findInstallable(osUpdateInstallRequestDevice);
        for (OsUpdateOnDevice osUpdateOnDevice : namedOsUpdateOnDevices) {
            osUpdateOnDevice.setLastInstallRequestFailure(OsUpdateInstallRequestFailure.NOT_DELIVERED);
        }
        osUpdateOnDeviceRepository.saveAll(namedOsUpdateOnDevices);
    }

    // The updates the command names that still wait on its device.
    private List<OsUpdateOnDevice> findInstallable(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice) {
        String tenantId = osUpdateInstallRequestDevice.getTenantId();
        String machineId = osUpdateInstallRequestDevice.getMachineId();
        List<String> identifiers = osUpdateInstallRequestDevice.getIdentifiers();
        Set<String> namedIdentifiers = Set.copyOf(identifiers);
        List<OsUpdateOnDevice> installableOsUpdateOnDevices = osUpdateOnDeviceRepository
                .findByTenantIdAndMachineIdAndStatusIn(tenantId, machineId, INSTALLABLE_STATUSES);
        return installableOsUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> namedIdentifiers.contains(osUpdateOnDevice.getIdentifier()))
                .toList();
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
        OsUpdateOnDeviceStatus reportedStatus = toStatus(pendingUpdate);
        boolean stillInstalling = isStillInstalling(storedOsUpdateOnDevice, reportedStatus, lastInstallFailedAt);
        OsUpdateOnDeviceStatus status = stillInstalling ? OsUpdateOnDeviceStatus.INSTALLING : reportedStatus;
        String installRequestId = stillInstalling ? storedOsUpdateOnDevice.getInstallRequestId() : null;
        Instant installingSince = stillInstalling ? storedOsUpdateOnDevice.getInstallingSince() : null;
        OsUpdateInstallRequestFailure lastInstallRequestFailure =
                toLastInstallRequestFailure(storedOsUpdateOnDevice, reportedStatus, lastInstallFailedAt);
        Long version = storedOsUpdateOnDevice == null ? null : storedOsUpdateOnDevice.getVersion();
        return OsUpdateOnDevice.builder()
                .id(id)
                .version(version)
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
                .installRequestId(installRequestId)
                .installingSince(installingSince)
                .lastInstallRequestFailure(lastInstallRequestFailure)
                .build();
    }

    // WARNING: a report keeps INSTALLING while it shows no outcome of the command: the update still waits on the
    // device and its last failed install is the one known before the command.
    private static boolean isStillInstalling(OsUpdateOnDevice storedOsUpdateOnDevice,
                                             OsUpdateOnDeviceStatus reportedStatus, Instant lastInstallFailedAt) {
        boolean installing = storedOsUpdateOnDevice != null
                && storedOsUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.INSTALLING;
        return installing && isUnchangedSince(storedOsUpdateOnDevice, reportedStatus, lastInstallFailedAt);
    }

    private static OsUpdateInstallRequestFailure toLastInstallRequestFailure(OsUpdateOnDevice storedOsUpdateOnDevice,
                                                                             OsUpdateOnDeviceStatus reportedStatus,
                                                                             Instant lastInstallFailedAt) {
        boolean unchanged = storedOsUpdateOnDevice != null
                && isUnchangedSince(storedOsUpdateOnDevice, reportedStatus, lastInstallFailedAt);
        return unchanged ? storedOsUpdateOnDevice.getLastInstallRequestFailure() : null;
    }

    // The report shows the update as the stored row knew it before any install command: still waiting, with the
    // same last failed install or none.
    private static boolean isUnchangedSince(OsUpdateOnDevice storedOsUpdateOnDevice,
                                            OsUpdateOnDeviceStatus reportedStatus, Instant lastInstallFailedAt) {
        return INSTALLABLE_STATUSES.contains(reportedStatus)
                && Objects.equals(lastInstallFailedAt, storedOsUpdateOnDevice.getLastInstallFailedAt());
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
