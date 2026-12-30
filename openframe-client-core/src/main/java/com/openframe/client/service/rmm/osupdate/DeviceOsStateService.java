package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.DeviceOsReportMetrics;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsRebootPending;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateRestartPrompt;
import com.openframe.data.nats.osupdate.OsUpdateRestartPromptService;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DeviceOsStateService {

    private static final List<String> UNREADABLE_ONLY = List.of("UNREADABLE");

    private final DeviceOsStateRepository deviceOsStateRepository;
    private final DeviceOsReportMetrics deviceOsReportMetrics;
    private final OsUpdatePolicyAutoAddService osUpdatePolicyAutoAddService;
    private final OsUpdateRestartPromptService osUpdateRestartPromptService;

    // false = a newer report of this device is already stored, so nothing of this one may be applied.
    public boolean saveIfNotOlder(DeviceOsState reportedState) {
        return deviceOsStateRepository
                .findByTenantIdAndMachineId(reportedState.getTenantId(), reportedState.getMachineId())
                .map(storedState -> replaceIfNotOlder(storedState, reportedState))
                .orElseGet(() -> saveFirstState(reportedState));
    }

    private boolean replaceIfNotOlder(DeviceOsState storedState, DeviceOsState reportedState) {
        if (isOlder(reportedState, storedState)) {
            return false;
        }
        replaceStoredState(storedState, reportedState);
        return true;
    }

    private boolean saveFirstState(DeviceOsState reportedState) {
        Instant rebootPendingSince = resolveRebootPendingSince(reportedState, reportedState.getReceivedAt());
        reportedState.setRebootPendingSince(rebootPendingSince);
        // Before the save: see OsUpdatePolicyAutoAddService.addNewDevice.
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);
        deviceOsStateRepository.save(reportedState);
        deviceOsReportMetrics.recordFirstReport(reportedState.getPlatform());
        return true;
    }

    // The version is the stored one: when another report replaced the state meanwhile, the save fails and the
    // report is delivered again instead of overwriting it.
    // WARNING: the policy and the restart prompt are the stored ones as well: the report of the agent knows nothing
    // of them. The prompt ends once the device reports no restart pending, or that it left OS update management.
    private void replaceStoredState(DeviceOsState storedState, DeviceOsState reportedState) {
        Instant rebootPendingSince = resolveRebootPendingSince(reportedState, storedState.getRebootPendingSince());
        OsUpdateRestartPrompt restartPrompt = storedState.getRestartPrompt();
        String promptEndReason = resolvePromptEndReason(reportedState);
        boolean promptEnds = restartPrompt != null && promptEndReason != null;
        reportedState.setId(storedState.getId());
        reportedState.setVersion(storedState.getVersion());
        reportedState.setOsUpdatePolicyId(storedState.getOsUpdatePolicyId());
        reportedState.setRebootPendingSince(rebootPendingSince);
        reportedState.setRestartPrompt(promptEnds ? null : restartPrompt);
        reportedState.setLastScanAt(latestOf(storedState.getLastScanAt(), reportedState.getLastScanAt()));
        if (reportedState.getWindowsStabilityIndex() == null) {
            reportedState.setWindowsStabilityIndex(storedState.getWindowsStabilityIndex());
        }
        if (restartPrompt != null && !promptEnds) {
            osUpdateRestartPromptService.holdDeadlineRestartAgainIfOver(reportedState);
        }
        deviceOsStateRepository.save(reportedState);
        if (promptEnds) {
            osUpdateRestartPromptService.endPrompt(reportedState.getMachineId(), restartPrompt, promptEndReason);
        }
        deviceOsReportMetrics.recordReportInterval(
                reportedState.getPlatform(), storedState.getReceivedAt(), reportedState.getReceivedAt());
    }

    // WARNING: after a restart Windows may report its own last search, older than the scan the agent ran: the scan
    // time would go back.
    private static Instant latestOf(Instant storedLastScanAt, Instant reportedLastScanAt) {
        if (storedLastScanAt == null || reportedLastScanAt == null) {
            return reportedLastScanAt == null ? storedLastScanAt : reportedLastScanAt;
        }
        return reportedLastScanAt.isBefore(storedLastScanAt) ? storedLastScanAt : reportedLastScanAt;
    }

    // null = the prompt goes on.
    // WARNING: a report that is NOT_MANAGEABLE carries no rebootPending, so without its own reason the prompt would
    // never end. Windows Update that did not answer (UNREADABLE alone) is no such reason: old agents report it
    // after every restart with an update.
    private static String resolvePromptEndReason(DeviceOsState reportedState) {
        if (reportedState.getRebootPending() == OsRebootPending.NO) {
            return "the device restarted";
        }
        if (hasLeftManagement(reportedState.getManageability())) {
            return "the device left OS update management";
        }
        return null;
    }

    private static boolean hasLeftManagement(OsUpdateManageability manageability) {
        return manageability != null
                && manageability.getState() == OsUpdateManageabilityState.NOT_MANAGEABLE
                && !UNREADABLE_ONLY.equals(manageability.getReasons());
    }

    private static boolean isOlder(DeviceOsState reportedState, DeviceOsState storedState) {
        return reportedState.getReceivedAt().isBefore(storedState.getReceivedAt());
    }

    // The moment the reboot became pending is kept while the device keeps reporting it.
    private static Instant resolveRebootPendingSince(DeviceOsState reportedState, Instant pendingSince) {
        if (reportedState.getRebootPending() != OsRebootPending.YES) {
            return null;
        }
        return pendingSince != null ? pendingSince : reportedState.getReceivedAt();
    }
}
