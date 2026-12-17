package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.DeviceOsReportMetrics;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsRebootPending;
import com.openframe.data.document.rmm.osupdate.OsUpdateRestartPrompt;
import com.openframe.data.nats.osupdate.OsUpdateRestartPromptService;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class DeviceOsStateService {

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
    // of them. The prompt ends once the device reports no restart pending.
    private void replaceStoredState(DeviceOsState storedState, DeviceOsState reportedState) {
        Instant rebootPendingSince = resolveRebootPendingSince(reportedState, storedState.getRebootPendingSince());
        OsUpdateRestartPrompt restartPrompt = storedState.getRestartPrompt();
        boolean promptEnds = restartPrompt != null && reportedState.getRebootPending() == OsRebootPending.NO;
        reportedState.setId(storedState.getId());
        reportedState.setVersion(storedState.getVersion());
        reportedState.setOsUpdatePolicyId(storedState.getOsUpdatePolicyId());
        reportedState.setRebootPendingSince(rebootPendingSince);
        reportedState.setRestartPrompt(promptEnds ? null : restartPrompt);
        if (restartPrompt != null && !promptEnds) {
            osUpdateRestartPromptService.holdDeadlineRestartAgainIfOver(reportedState);
        }
        deviceOsStateRepository.save(reportedState);
        if (promptEnds) {
            osUpdateRestartPromptService.endPrompt(reportedState.getMachineId(), restartPrompt);
        }
        deviceOsReportMetrics.recordReportInterval(
                reportedState.getPlatform(), storedState.getReceivedAt(), reportedState.getReceivedAt());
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
