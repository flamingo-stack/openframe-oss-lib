package com.openframe.client.listener.packageupdate;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.core.util.SoftwareVersions;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.software.PackageUpdateRequest;
import com.openframe.data.nats.packageupdate.PackageUpdateStatusMessage;
import com.openframe.data.nats.packageupdate.PackageUpdateStatusMessage.Done;
import com.openframe.data.nats.packageupdate.PackageUpdateStatusMessage.Failed;
import com.openframe.data.nats.packageupdate.PackageUpdateStatusMessage.State;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.service.rmm.software.PackageCatalogVersions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Component
// the adopt status processor records through it as well, and runs without the package-update key
@ConditionalOnProperty(name = "openframe.rmm.software.enabled", havingValue = "true")
@RequiredArgsConstructor
public class PackageUpdateExecutionRecorder {

    static final String SUPERSEDED_ERROR = "Superseded by a newer update request";
    static final String FAILED_ERROR = "Update failed";
    static final String UNDELIVERED_ERROR = "The device did not receive the update";
    static final String NO_APPLICABLE_UPDATE_ERROR = "No applicable update for this install: installed %s, target %s";

    private final ScriptExecutionRepository scriptExecutionRepository;
    private final PackageCatalogVersions packageCatalogVersions;
    private final AgentAudit agentAudit;

    public void record(PackageUpdateRequest request, String machineId, PackageUpdateStatusMessage event) {
        ScriptExecution row = historyRow(request, machineId).orElse(null);
        if (row == null) {
            return;
        }
        if (event.getState() == State.WAITING && isWaiting(row)) {
            return;
        }
        Instant now = Instant.now();
        switch (event.getState()) {
            case WAITING -> markWaiting(row);
            case DONE -> {
                markDone(row, request, event, now);
                keepManagerOutput(row, event);
            }
            case FAILED -> {
                markFailed(row, event.getFailed(), now);
                keepManagerOutput(row, event);
            }
        }
        row.setStatusChangedAt(now);
        scriptExecutionRepository.save(row);
        recordEnd(row, event);
    }

    private void recordEnd(ScriptExecution row, PackageUpdateStatusMessage event) {
        if (event.getState() == State.WAITING) {
            return;
        }
        Failed failed = event.getFailed();
        Failed.Reason reason = failed == null ? null : failed.getReason();
        switch (reason) {
            case SUPERSEDED -> agentAudit.recordRunSuperseded(row);
            case NOT_SUPPORTED -> agentAudit.recordRunNotSupported(row);
            case null, default -> agentAudit.recordRunEnd(row);
        }
    }

    private static boolean isSuperseded(Failed failed) {
        return failed != null && failed.getReason() == Failed.Reason.SUPERSEDED;
    }

    public void recordUndelivered(PackageUpdateRequest request, String machineId, DeliveryFailure failure) {
        String error = UNDELIVERED_ERROR + " (" + failure + ")";
        finish(request, machineId, ExecutionStatus.FAILED, ExecutionFailureReason.NO_ACK, null, error)
                .ifPresent(row -> agentAudit.recordRunUndelivered(row, DeliveryType.PACKAGE_UPDATE, failure));
    }

    public void recordDone(PackageUpdateRequest request, String machineId, String summary) {
        finish(request, machineId, ExecutionStatus.SUCCESS, null, summary, null)
                .ifPresent(agentAudit::recordRunEnd);
    }

    public void recordFailed(PackageUpdateRequest request, String machineId, String error) {
        finish(request, machineId, ExecutionStatus.FAILED, ExecutionFailureReason.SYSTEM_SCRIPT_ERROR, null, error)
                .ifPresent(agentAudit::recordRunEnd);
    }

    public void recordNotSupported(PackageUpdateRequest request, String machineId, String error) {
        finish(request, machineId, ExecutionStatus.FAILED, ExecutionFailureReason.SYSTEM_SCRIPT_ERROR, null, error)
                .ifPresent(agentAudit::recordRunNotSupported);
    }

    public void recordAdoptUndelivered(PackageUpdateRequest request, String machineId, String error,
                                     DeliveryFailure failure) {
        finish(request, machineId, ExecutionStatus.FAILED, ExecutionFailureReason.SYSTEM_SCRIPT_ERROR, null, error)
                .ifPresent(row -> agentAudit.recordRunUndelivered(row, DeliveryType.PACKAGE_ADOPT, failure));
    }

    private Optional<ScriptExecution> finish(PackageUpdateRequest request, String machineId, ExecutionStatus status,
                                             ExecutionFailureReason failureReason, String stdout, String error) {
        ScriptExecution row = historyRow(request, machineId).orElse(null);
        if (row == null) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        update(row, status, failureReason, now, null, stdout, error);
        row.setStatusChangedAt(now);
        scriptExecutionRepository.save(row);
        return Optional.of(row);
    }

    private Optional<ScriptExecution> historyRow(PackageUpdateRequest request, String machineId) {
        if (request == null || request.getExecutionId() == null) {
            return Optional.empty();
        }
        Optional<ScriptExecution> row = scriptExecutionRepository
                .findByTenantIdAndExecutionIdAndMachineIdAndPackageUpdateRequestId(
                        request.getTenantId(), request.getExecutionId(), machineId, request.getRequestId());
        if (row.isEmpty()) {
            log.warn("[package-update] no history row for requestId={} executionId={} machineId={}",
                    request.getRequestId(), request.getExecutionId(), machineId);
        }
        return row;
    }

    private static boolean isWaiting(ScriptExecution row) {
        return row.getStatus() == ExecutionStatus.RUNNING && Boolean.TRUE.equals(row.getWaiting());
    }

    private static void markWaiting(ScriptExecution row) {
        if (row.getStatus() != ExecutionStatus.RUNNING) {
            update(row, ExecutionStatus.RUNNING, null, null, null, null, null);
        }
        row.setWaiting(true);
    }

    // the manager may find no update for an install the catalog has a newer version of: nothing changed on the device
    private void markDone(ScriptExecution row, PackageUpdateRequest request, PackageUpdateStatusMessage event, Instant now) {
        String summary = summary(event);
        if (isAlreadyLatest(event) && hasCatalogVersion(request)) {
            String installedVersion = event.getInstalledVersion();
            String targetVersion = packageCatalogVersions.shownLatest(request.getPackageManager(),
                    request.getPackageName(), request.getBrewPackageType());
            if (SoftwareVersions.compare(installedVersion, targetVersion) < 0) {
                String error = NO_APPLICABLE_UPDATE_ERROR.formatted(installedVersion, targetVersion);
                update(row, ExecutionStatus.FAILED, ExecutionFailureReason.SYSTEM_SCRIPT_ERROR, now, null, summary, error);
                return;
            }
        }
        update(row, ExecutionStatus.SUCCESS, null, now, null, summary, null);
    }

    private static boolean isAlreadyLatest(PackageUpdateStatusMessage event) {
        Done done = event.getDone();
        return done != null && done.getResult() == Done.Result.ALREADY_LATEST && hasText(event.getInstalledVersion());
    }

    private boolean hasCatalogVersion(PackageUpdateRequest request) {
        return packageCatalogVersions.hasShownLatest(request.getPackageManager(), request.getPackageName(),
                request.getBrewPackageType());
    }

    private static void markFailed(ScriptExecution row, Failed failed, Instant now) {
        ExecutionFailureReason failureReason = failureReason(failed);
        Integer exitCode = exitCode(failed);
        String error = error(failed);
        update(row, ExecutionStatus.FAILED, failureReason, now, exitCode, null, error);
    }

    private static void update(ScriptExecution row, ExecutionStatus status, ExecutionFailureReason failureReason,
                               Instant finishedAt, Integer exitCode, String stdout, String error) {
        row.setStatus(status);
        row.setFailureReason(failureReason);
        row.setWaiting(null);
        row.setFinishedAt(finishedAt);
        row.setExitCode(exitCode);
        row.setStdout(stdout);
        row.setStdoutTruncated(null);
        row.setStderr(null);
        row.setStderrTruncated(null);
        row.setError(error);
    }

    // the package manager's own output of the run; the summary line stays first
    private static void keepManagerOutput(ScriptExecution row, PackageUpdateStatusMessage event) {
        String stdout = event.getStdout();
        if (hasText(stdout)) {
            String summary = row.getStdout();
            String shown = hasText(summary) ? summary + "\n\n" + stdout : stdout;
            row.setStdout(capped(shown));
            row.setStdoutTruncated(shown.length() > ScriptExecution.MAX_OUTPUT_BYTES);
        }
        String stderr = event.getStderr();
        if (hasText(stderr)) {
            row.setStderr(capped(stderr));
            row.setStderrTruncated(stderr.length() > ScriptExecution.MAX_OUTPUT_BYTES);
        }
    }

    private static String capped(String output) {
        return output.length() > ScriptExecution.MAX_OUTPUT_BYTES
                ? output.substring(0, ScriptExecution.MAX_OUTPUT_BYTES)
                : output;
    }

    private static String summary(PackageUpdateStatusMessage event) {
        Done done = event.getDone();
        boolean latest = done != null && done.getResult() == Done.Result.ALREADY_LATEST;
        String summary = latest ? "Already up to date" : "Updated";
        if (hasText(event.getInstalledVersion())) {
            summary += " (" + event.getInstalledVersion() + ")";
        }
        if (done != null && Boolean.TRUE.equals(done.getRebootRequired())) {
            summary += ", reboot required";
        }
        return summary + ".";
    }

    private static String error(Failed failed) {
        if (failed == null) {
            return FAILED_ERROR;
        }
        if (isSuperseded(failed)) {
            return SUPERSEDED_ERROR;
        }
        String reason = failed.getReason() == null ? FAILED_ERROR : failed.getReason().name();
        return hasText(failed.getMessage()) ? reason + ": " + failed.getMessage() : reason;
    }

    private static ExecutionFailureReason failureReason(Failed failed) {
        if (failed == null || failed.getReason() == null) {
            return ExecutionFailureReason.SYSTEM_SCRIPT_ERROR;
        }
        return switch (failed.getReason()) {
            case TIMEOUT -> ExecutionFailureReason.AGENT_TIMED_OUT;
            case MANAGER_MISSING, NOT_SUPPORTED -> ExecutionFailureReason.COULD_NOT_LAUNCH;
            case SUPERSEDED -> null;
            case MANAGER_ERROR, CLOSE_FAILED, NOT_INSTALLED, NOT_UPGRADABLE -> ExecutionFailureReason.SYSTEM_SCRIPT_ERROR;
        };
    }

    private static Integer exitCode(Failed failed) {
        return failed == null || failed.getExitCode() == null ? null : failed.getExitCode().intValue();
    }
}
