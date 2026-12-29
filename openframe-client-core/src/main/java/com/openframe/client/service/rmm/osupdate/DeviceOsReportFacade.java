package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.DeviceOsReportMetrics;
import com.openframe.client.service.rmm.osupdate.parser.DeviceOsReportParser;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.nats.osupdate.OsUpdatePolicyStateService;
import com.openframe.data.repository.device.MachineRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class DeviceOsReportFacade {

    private final MachineRepository machineRepository;
    private final DeviceOsReportParser deviceOsReportParser;
    private final DeviceOsStateService deviceOsStateService;
    private final OsUpdateService osUpdateService;
    private final DeviceOsPendingUpdateService deviceOsPendingUpdateService;
    private final OsUpdateOnDeviceService osUpdateOnDeviceService;
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    private final DeviceOsUpdateHistoryLogService deviceOsUpdateHistoryLogService;
    private final OsUpdateStabilityService osUpdateStabilityService;
    private final OsUpdateUnstableEpisodeService osUpdateUnstableEpisodeService;
    private final OsUpdateUnstableNotificationService osUpdateUnstableNotificationService;
    private final OsUpdatePolicyStateService osUpdatePolicyStateService;
    private final DeviceOsReportMetrics deviceOsReportMetrics;

    public DeviceOsReportOutcome applyReport(String machineId, byte[] payload, Instant receivedAt) {
        return machineRepository.findByMachineId(machineId)
                .map(machine -> applyReport(machine, payload, receivedAt))
                .orElseGet(() -> ignoreUnknownMachine(machineId));
    }

    private static DeviceOsReportOutcome ignoreUnknownMachine(String machineId) {
        log.warn("OS report of unknown machine {}, ignoring", machineId);
        return DeviceOsReportOutcome.UNKNOWN_MACHINE;
    }

    private DeviceOsReportOutcome applyReport(Machine machine, byte[] payload, Instant receivedAt) {
        String machineId = machine.getMachineId();
        if (DeviceStatus.FROZEN.contains(machine.getStatus())) {
            log.debug("Ignoring OS report of machineId={} in status {}", machineId, machine.getStatus());
            return DeviceOsReportOutcome.FROZEN_MACHINE;
        }

        DeviceOsReport deviceOsReport = deviceOsReportParser.parse(machine, payload, receivedAt);

        boolean stateSaved = deviceOsStateService.saveIfNotOlder(deviceOsReport.getDeviceOsState());
        if (!stateSaved) {
            log.info("Ignoring OS report of machineId={} received at {}: a newer one is applied", machineId, receivedAt);
            return DeviceOsReportOutcome.IGNORED_OLDER;
        }

        List<DeviceOsPendingUpdate> pendingUpdates = replaceOrKeepPendingUpdates(machine, deviceOsReport);
        List<OsUpdateStability> ratedStabilities = refreshStability(machine, deviceOsReport, receivedAt);
        osUpdateOnDeviceService.replaceOsUpdateOnDevices(machine, deviceOsReport.getDeviceOsState(), pendingUpdates,
                deviceOsReport.getHistoryEntries(), ratedStabilities);

        List<DeviceOsUpdateHistoryEntry> newHistoryEntries =
                deviceOsUpdateHistoryService.saveMissing(machine, deviceOsReport.getHistoryEntries());
        deviceOsUpdateHistoryLogService.logNewEntries(newHistoryEntries);

        osUpdatePolicyStateService.sendIfReportedStateDiffers(deviceOsReport.getDeviceOsState());

        deviceOsReportMetrics.recordApplied(deviceOsReport);
        return DeviceOsReportOutcome.APPLIED;
    }

    // Returns the stabilities the report rated: none when rating them failed, so the rows keep their stored scores.
    // WARNING: the stability of updates is an extra of the report: its failure must not lose the report. Nothing is
    // lost for good: each report computes the stability again from the device's logs.
    private List<OsUpdateStability> refreshStability(Machine machine, DeviceOsReport deviceOsReport,
                                                     Instant receivedAt) {
        String machineId = machine.getMachineId();
        List<OsUpdateStability> ratedStabilities = List.of();
        try {
            ratedStabilities = osUpdateStabilityService.applyReport(deviceOsReport, receivedAt);
            List<OsUpdateStability> unstableBatch =
                    osUpdateUnstableEpisodeService.markUnstable(ratedStabilities, receivedAt);
            osUpdateUnstableNotificationService.notifyUnstable(machine, unstableBatch);
        } catch (Exception stabilityFailure) {
            log.error("OS update stability of machineId={} not refreshed", machineId, stabilityFailure);
            deviceOsReportMetrics.recordStabilityFailed(stabilityFailure);
        }
        return ratedStabilities;
    }

    // The device could not read its updates = its stored pending updates stay as they are.
    private List<DeviceOsPendingUpdate> replaceOrKeepPendingUpdates(Machine machine, DeviceOsReport deviceOsReport) {
        if (!deviceOsReport.isPendingUpdatesReadable()) {
            return deviceOsPendingUpdateService.listPendingUpdates(machine);
        }
        osUpdateService.saveReported(deviceOsReport.getOsUpdates());
        return deviceOsPendingUpdateService.replacePendingUpdates(
                machine, deviceOsReport.getPendingUpdates(), deviceOsReport.getHistoryEntries());
    }
}
