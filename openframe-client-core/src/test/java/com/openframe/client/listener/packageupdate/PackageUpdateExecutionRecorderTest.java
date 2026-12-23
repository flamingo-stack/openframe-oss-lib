package com.openframe.client.listener.packageupdate;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.packagesearch.PackageManagerType;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PackageUpdateExecutionRecorderTest {

    @Mock private ScriptExecutionRepository scriptExecutionRepository;
    @Mock private PackageCatalogVersions packageCatalogVersions;
    @Mock private AgentAudit agentAudit;

    @InjectMocks private PackageUpdateExecutionRecorder recorder;

    private final PackageUpdateRequest request = PackageUpdateRequest.builder()
            .tenantId("t1").requestId("req-1").executionId("exec-1").build();

    private ScriptExecution rowFound(ExecutionStatus status) {
        ScriptExecution row = ScriptExecution.builder()
                .tenantId("t1").executionId("exec-1").machineId("m1").packageUpdateRequestId("req-1")
                .status(status).build();
        when(scriptExecutionRepository.findByTenantIdAndExecutionIdAndMachineIdAndPackageUpdateRequestId(
                "t1", "exec-1", "m1", "req-1")).thenReturn(Optional.of(row));
        return row;
    }

    private PackageUpdateRequest stubWingetCatalogVersion(String catalogVersion) {
        when(packageCatalogVersions.hasShownLatest(PackageManagerType.WINGET, "Microsoft.PowerShell", null)).thenReturn(true);
        when(packageCatalogVersions.shownLatest(PackageManagerType.WINGET, "Microsoft.PowerShell", null))
                .thenReturn(catalogVersion);
        return PackageUpdateRequest.builder()
                .tenantId("t1").requestId("req-1").executionId("exec-1")
                .packageManager(PackageManagerType.WINGET).packageName("Microsoft.PowerShell").build();
    }

    private static PackageUpdateStatusMessage event(State state) {
        PackageUpdateStatusMessage e = new PackageUpdateStatusMessage();
        e.setRequestId("req-1");
        e.setState(state);
        return e;
    }

    private static PackageUpdateStatusMessage done(Done.Result result, String installedVersion, Boolean reboot) {
        PackageUpdateStatusMessage e = event(State.DONE);
        Done d = new Done();
        d.setResult(result);
        d.setRebootRequired(reboot);
        e.setDone(d);
        e.setInstalledVersion(installedVersion);
        return e;
    }

    private static PackageUpdateStatusMessage failed(Failed.Reason reason, String message, Long exitCode) {
        PackageUpdateStatusMessage e = event(State.FAILED);
        Failed f = new Failed();
        f.setReason(reason);
        f.setMessage(message);
        f.setExitCode(exitCode);
        e.setFailed(f);
        return e;
    }

    @Test
    void waiting_marksQueuedRowRunning() {
        ScriptExecution row = rowFound(ExecutionStatus.QUEUED);

        recorder.record(request, "m1", event(State.WAITING));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(row.getWaiting()).isTrue();
        assertThat(row.getStatusChangedAt()).isNotNull();
        verify(scriptExecutionRepository).save(row);
        verifyNoInteractions(agentAudit);
    }

    @Test
    void waiting_onARunningRowWithoutTheFlag_marksItWaiting() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        row.setStdout("kept");

        recorder.record(request, "m1", event(State.WAITING));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(row.getWaiting()).isTrue();
        assertThat(row.getStdout()).isEqualTo("kept");
        verify(scriptExecutionRepository).save(row);
    }

    @Test
    void waiting_afterAFailedAttempt_clearsTheOldOutcome() {
        ScriptExecution row = rowFound(ExecutionStatus.FAILED);
        row.setError("TIMEOUT");
        row.setExitCode(1);

        recorder.record(request, "m1", event(State.WAITING));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(row.getFinishedAt()).isNull();
        assertThat(row.getError()).isNull();
        assertThat(row.getExitCode()).isNull();
    }

    @Test
    void waiting_againWhileWaiting_writesNothing() {
        rowFound(ExecutionStatus.RUNNING).setWaiting(true);

        recorder.record(request, "m1", event(State.WAITING));

        verify(scriptExecutionRepository, never()).save(any());
    }

    @Test
    void done_upgraded_succeedsWithSummary() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        row.setWaiting(true);

        recorder.record(request, "m1", done(Done.Result.UPGRADED, "4.36.140", true));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(row.getWaiting()).isNull();
        assertThat(row.getFinishedAt()).isNotNull();
        assertThat(row.getStdout()).isEqualTo("Updated (4.36.140), reboot required.");
        assertThat(row.getError()).isNull();
        verify(scriptExecutionRepository).save(row);
        verify(agentAudit).recordRunEnd(row);
    }

    @Test
    void done_withManagerOutput_keepsItUnderTheSummary() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        PackageUpdateStatusMessage done = done(Done.Result.UPGRADED, "4.36.140", false);
        done.setStdout("==> Upgrading slack");

        recorder.record(request, "m1", done);

        assertThat(row.getStdout()).isEqualTo("Updated (4.36.140).\n\n==> Upgrading slack");
        assertThat(row.getStdoutTruncated()).isFalse();
        assertThat(row.getStderr()).isNull();
    }

    @Test
    void failed_withManagerOutput_keepsBothStreams_longOnesCut() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        PackageUpdateStatusMessage failed = failed(Failed.Reason.MANAGER_ERROR, "brew exited 1", 1L);
        failed.setStdout("==> Upgrading slack");
        failed.setStderr("e".repeat(ScriptExecution.MAX_OUTPUT_BYTES + 1));

        recorder.record(request, "m1", failed);

        assertThat(row.getError()).isEqualTo("MANAGER_ERROR: brew exited 1");
        assertThat(row.getStdout()).isEqualTo("==> Upgrading slack");
        assertThat(row.getStderr()).hasSize(ScriptExecution.MAX_OUTPUT_BYTES);
        assertThat(row.getStderrTruncated()).isTrue();
    }

    @Test
    void waiting_afterAFailedAttemptWithOutput_clearsTheOutput() {
        ScriptExecution row = rowFound(ExecutionStatus.FAILED);
        row.setStderr("old output");
        row.setStderrTruncated(true);

        recorder.record(request, "m1", event(State.WAITING));

        assertThat(row.getStderr()).isNull();
        assertThat(row.getStderrTruncated()).isNull();
    }

    @Test
    void done_alreadyLatest_succeeds() {
        ScriptExecution row = rowFound(ExecutionStatus.QUEUED);

        recorder.record(request, "m1", done(Done.Result.ALREADY_LATEST, "4.36.140", false));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(row.getStdout()).isEqualTo("Already up to date (4.36.140).");
    }

    @Test
    void record_alreadyLatestBelowTheCatalogVersion_failsAsNoApplicableUpdate() {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        PackageUpdateRequest wingetRequest = stubWingetCatalogVersion("7.7.0.0");

        // execution
        recorder.record(wingetRequest, "m1", done(Done.Result.ALREADY_LATEST, "7.6.10.0", false));

        // verifications
        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.getFailureReason()).isEqualTo(ExecutionFailureReason.SYSTEM_SCRIPT_ERROR);
        assertThat(row.getError()).isEqualTo("No applicable update for this install: installed 7.6.10.0, target 7.7.0.0");
        assertThat(row.getStdout()).isEqualTo("Already up to date (7.6.10.0).");
        assertThat(row.getFinishedAt()).isNotNull();
        verify(scriptExecutionRepository).save(row);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7.7.0.0", "7.8.1.0"})
    void record_alreadyLatestAtOrAboveTheCatalogVersion_succeeds(String installedVersion) {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        PackageUpdateRequest wingetRequest = stubWingetCatalogVersion("7.7.0.0");

        // execution
        recorder.record(wingetRequest, "m1", done(Done.Result.ALREADY_LATEST, installedVersion, false));

        // verifications
        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(row.getFailureReason()).isNull();
        assertThat(row.getError()).isNull();
    }

    @Test
    void record_alreadyLatestOfAPackageTheCatalogLacks_succeeds() {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        PackageUpdateRequest chocoRequest = PackageUpdateRequest.builder()
                .tenantId("t1").requestId("req-1").executionId("exec-1")
                .packageManager(PackageManagerType.CHOCO).packageName("git").build();
        when(packageCatalogVersions.hasShownLatest(PackageManagerType.CHOCO, "git", null)).thenReturn(false);

        // execution
        recorder.record(chocoRequest, "m1", done(Done.Result.ALREADY_LATEST, "2.40.0", false));

        // verifications
        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        verify(packageCatalogVersions, never()).shownLatest(PackageManagerType.CHOCO, "git", null);
    }

    @Test
    void record_upgraded_succeedsWithoutAskingTheCatalog() {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);

        // execution
        recorder.record(request, "m1", done(Done.Result.UPGRADED, "7.7.0.0", false));

        // verifications
        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        verifyNoInteractions(packageCatalogVersions);
    }

    @Test
    void failed_failsWithReasonMessageAndExitCode() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        row.setWaiting(true);

        recorder.record(request, "m1", failed(Failed.Reason.MANAGER_ERROR, "winget exited 1", 1L));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.getWaiting()).isNull();
        assertThat(row.getFinishedAt()).isNotNull();
        assertThat(row.getError()).isEqualTo("MANAGER_ERROR: winget exited 1");
        assertThat(row.getFailureReason()).isEqualTo(ExecutionFailureReason.SYSTEM_SCRIPT_ERROR);
        assertThat(row.getExitCode()).isEqualTo(1);
        assertThat(row.getStdout()).isNull();
    }

    @Test
    void notInstalled_keepsTheReasonOnTheRow() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);

        recorder.record(request, "m1", failed(Failed.Reason.NOT_INSTALLED, null, null));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.getError()).isEqualTo("NOT_INSTALLED");
    }

    @Test
    void superseded_closesTheRow() {
        // a newer request carries the update on under another execution — this one will not finish it
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);

        recorder.record(request, "m1", failed(Failed.Reason.SUPERSEDED, null, null));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.getError()).isEqualTo(PackageUpdateExecutionRecorder.SUPERSEDED_ERROR);
        verify(agentAudit).recordRunSuperseded(row);
    }

    @ParameterizedTest
    @CsvSource({
            "TIMEOUT, AGENT_TIMED_OUT",
            "MANAGER_MISSING, COULD_NOT_LAUNCH",
            "NOT_SUPPORTED, COULD_NOT_LAUNCH",
            "MANAGER_ERROR, SYSTEM_SCRIPT_ERROR",
            "CLOSE_FAILED, SYSTEM_SCRIPT_ERROR",
            "NOT_INSTALLED, SYSTEM_SCRIPT_ERROR",
            "NOT_UPGRADABLE, SYSTEM_SCRIPT_ERROR"
    })
    void failed_mapsTheUpdateReasonToTheFailureReason(Failed.Reason reason, ExecutionFailureReason expected) {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);

        recorder.record(request, "m1", failed(reason, null, null));

        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.getFailureReason()).isEqualTo(expected);
    }

    @Test
    void superseded_hasNoFailureReason() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);
        row.setFailureReason(ExecutionFailureReason.NO_ACK);

        recorder.record(request, "m1", failed(Failed.Reason.SUPERSEDED, null, null));

        assertThat(row.getFailureReason()).isNull();
    }

    @Test
    void failedWithoutAReason_isASystemScriptError() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);

        recorder.record(request, "m1", failed(null, null, null));

        assertThat(row.getError()).isEqualTo(PackageUpdateExecutionRecorder.FAILED_ERROR);
        assertThat(row.getFailureReason()).isEqualTo(ExecutionFailureReason.SYSTEM_SCRIPT_ERROR);
        verify(agentAudit).recordRunEnd(row);
    }

    @Test
    void undelivered_failsTheRowWithTheDeliveryReason() {
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);

        recorder.recordUndelivered(request, "m1", DeliveryFailure.EXHAUSTED);

        verify(scriptExecutionRepository).save(row);
        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.getError()).isEqualTo("The device did not receive the update (EXHAUSTED)");
        assertThat(row.getFailureReason()).isEqualTo(ExecutionFailureReason.NO_ACK);
        assertThat(row.getFinishedAt()).isNotNull();
        assertThat(row.getStatusChangedAt()).isNotNull();
        assertThat(row.getExitCode()).isNull();
        verify(agentAudit).recordRunDeliveryFailed(row, DeliveryType.PACKAGE_UPDATE, DeliveryFailure.EXHAUSTED);
    }

    @Test
    void recordDone_rowOfTheRequest_successWithTheSummary() {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.QUEUED);

        // execution
        recorder.recordDone(request, "m1", "Adopted.");

        // verifications
        verify(scriptExecutionRepository).save(row);
        assertThat(row)
                .extracting(ScriptExecution::getStatus, ScriptExecution::getStdout, ScriptExecution::getError,
                        ScriptExecution::getFailureReason)
                .containsExactly(ExecutionStatus.SUCCESS, "Adopted.", null, null);
        assertThat(row.getFinishedAt()).isNotNull();
        assertThat(row.getStatusChangedAt()).isNotNull();
        verify(agentAudit).recordRunEnd(row);
    }

    @Test
    void recordFailed_rowOfTheRequest_failedWithTheError() {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.QUEUED);

        // execution
        recorder.recordFailed(request, "m1", "brew install --cask postman: exit 1");

        // verifications
        verify(scriptExecutionRepository).save(row);
        assertThat(row)
                .extracting(ScriptExecution::getStatus, ScriptExecution::getError, ScriptExecution::getFailureReason)
                .containsExactly(ExecutionStatus.FAILED, "brew install --cask postman: exit 1",
                        ExecutionFailureReason.SYSTEM_SCRIPT_ERROR);
        assertThat(row.getFinishedAt()).isNotNull();
        verify(agentAudit).recordRunEnd(row);
    }

    @Test
    void record_updateNotSupportedByTheDevice_storedAsNotSupported() {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.RUNNING);

        // execution
        recorder.record(request, "m1", failed(Failed.Reason.NOT_SUPPORTED, null, null));

        // verifications
        verify(agentAudit).recordRunNotSupported(row);
    }

    @Test
    void recordNotSupported_adoptRefusedByTheDevice_failedAndStoredAsNotSupported() {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.QUEUED);

        // execution
        recorder.recordNotSupported(request, "m1", "NOT_SUPPORTED");

        // verifications
        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
        verify(agentAudit).recordRunNotSupported(row);
    }

    @Test
    void recordAdoptUndelivered_adoptNeverReachedTheDevice_failedAndStoredAsUndelivered() {
        // setup
        ScriptExecution row = rowFound(ExecutionStatus.QUEUED);

        // execution
        recorder.recordAdoptUndelivered(request, "m1", "OFFLINE", DeliveryFailure.OFFLINE);

        // verifications
        assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
        verify(agentAudit).recordRunDeliveryFailed(row, DeliveryType.PACKAGE_ADOPT, DeliveryFailure.OFFLINE);
    }

    @Test
    void recordFailed_noRowOwnedByThisRequest_writesNothing() {
        // setup
        when(scriptExecutionRepository.findByTenantIdAndExecutionIdAndMachineIdAndPackageUpdateRequestId(
                "t1", "exec-1", "m1", "req-1")).thenReturn(Optional.empty());

        // execution
        recorder.recordFailed(request, "m1", "exit 1");

        // verifications
        verify(scriptExecutionRepository, never()).save(any(ScriptExecution.class));
    }

    @Test
    void undelivered_noRowOwnedByThisRequest_writesNothing() {
        when(scriptExecutionRepository.findByTenantIdAndExecutionIdAndMachineIdAndPackageUpdateRequestId(
                "t1", "exec-1", "m1", "req-1")).thenReturn(Optional.empty());

        recorder.recordUndelivered(request, "m1", DeliveryFailure.OFFLINE);
        recorder.recordUndelivered(null, "m1", DeliveryFailure.OFFLINE);

        verify(scriptExecutionRepository, never()).save(any());
    }

    @Test
    void noRowOwnedByThisRequest_writesNothing() {
        when(scriptExecutionRepository.findByTenantIdAndExecutionIdAndMachineIdAndPackageUpdateRequestId(
                "t1", "exec-1", "m1", "req-1")).thenReturn(Optional.empty());

        recorder.record(request, "m1", done(Done.Result.UPGRADED, null, null));

        verify(scriptExecutionRepository, never()).save(any());
    }

    @Test
    void requestWithoutExecution_isSkipped() {
        // requests dispatched before the request carried its execution id
        PackageUpdateRequest legacy = PackageUpdateRequest.builder().tenantId("t1").requestId("req-0").build();

        recorder.record(legacy, "m1", done(Done.Result.UPGRADED, null, null));
        recorder.record(null, "m1", done(Done.Result.UPGRADED, null, null));

        verifyNoInteractions(scriptExecutionRepository);
    }
}
