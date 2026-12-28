package com.openframe.stream.handler;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.schedule.DeviceFirstOnlineDispatch;
import com.openframe.data.document.rmm.schedule.DeviceOnlineDispatchStatus;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.model.enums.Destination;
import com.openframe.data.model.enums.EventHandlerType;
import com.openframe.data.repository.rmm.DeviceOnlineDispatchRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.audit.StreamAudit;
import com.openframe.stream.handler.rmm.ScriptExecutionHandler;
import com.openframe.stream.metrics.RmmExecutionMetrics;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import com.openframe.stream.service.rmm.ExecutionOutcomeClassifier;
import com.openframe.stream.service.rmm.ScheduleScriptExecutionAggregator;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScriptExecutionHandlerTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String EXECUTION_ID = "exec-1";
    private static final String MACHINE_ID = "machine-42";
    private static final String SCRIPT_ID = "script-1";
    private static final String SCHEDULE_ID = "sched-1";
    private static final String COMPLETED_COUNTER = "openframe.rmm.execution.completed";

    @Mock
    private ScriptExecutionRepository scriptExecutionRepository;
    @Mock
    private ScheduleScriptExecutionAggregator scheduleScriptExecutionAggregator;
    @Mock
    private DeviceOnlineDispatchRepository deviceOnlineDispatchRepository;
    @Mock
    private StreamAudit streamAudit;

    private ScriptExecutionHandler handler;
    private final ObjectMapper mapper = new JsonMapper();
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    @BeforeEach
    void setUp() {
        handler = new ScriptExecutionHandler(
                scriptExecutionRepository, scheduleScriptExecutionAggregator, deviceOnlineDispatchRepository,
                new RmmExecutionMetrics(meterRegistry), new ExecutionOutcomeClassifier(true),
                streamAudit);
    }

    @Test
    @DisplayName("getDestination is MONGO_HISTORY — the routing key the processor uses to dispatch SCRIPT_EXECUTED rows here")
    void getDestination_isMongoHistory() {
        assertThat(handler.getDestination()).isEqualTo(Destination.MONGO_HISTORY);
        assertThat(handler.getType()).isEqualTo(EventHandlerType.COMMON_TYPE);
    }

    @Test
    @DisplayName("handle: RUNNING row + exit 0 + no timeout + no error → transitions to SUCCESS; result fields copied verbatim, finishedAt + statusChangedAt set")
    void handle_success_transitionsRowToSuccess() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        ScriptExecution saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(saved.getExitCode()).isZero();
        assertThat(saved.getExecutionTimeMs()).isEqualTo(42L);
        assertThat(saved.getTimedOut()).isFalse();
        assertThat(saved.getStdout()).isEqualTo("ok\n");
        assertThat(saved.getStdoutTruncated()).isFalse();
        assertThat(saved.getFinishedAt()).isNotNull();
        assertThat(saved.getStatusChangedAt()).isNotNull();
        assertThat(meterRegistry.get(COMPLETED_COUNTER).tags("kind", "script", "status", "SUCCESS", "source", "MANUAL", "manager", "NONE").counter().count()).isEqualTo(1.0);
        verify(streamAudit).recordRunEnd(saved);
    }

    @Test
    @DisplayName("handle: result applies to a still-QUEUED row (agent's started-ack was lost) → transitions to SUCCESS")
    void handle_queuedRow_appliesResult() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setStatus(ExecutionStatus.QUEUED);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
    }

    @Test
    @DisplayName("handle: a schedule result flips that (machine, schedule) DISPATCHED sentinel to PROCESSED (find + guarded save)")
    void handle_marksDeviceOnlineDispatchProcessed() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setScheduleId(SCHEDULE_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));
        DeviceFirstOnlineDispatch sentinel = DeviceFirstOnlineDispatch.builder()
                .tenantId(TENANT_ID).machineId(MACHINE_ID).scheduleId(SCHEDULE_ID)
                .status(DeviceOnlineDispatchStatus.DISPATCHED).build();
        when(deviceOnlineDispatchRepository.findByTenantIdAndMachineIdAndScheduleId(TENANT_ID, MACHINE_ID, SCHEDULE_ID))
                .thenReturn(Optional.of(sentinel));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        ArgumentCaptor<DeviceFirstOnlineDispatch> captor = ArgumentCaptor.forClass(DeviceFirstOnlineDispatch.class);
        verify(deviceOnlineDispatchRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(DeviceOnlineDispatchStatus.PROCESSED);
    }

    @Test
    @DisplayName("handle: ad-hoc result (no scheduleId) → no DEVICE_ONLINE sentinel is touched")
    void handle_noScheduleId_doesNotTouchSentinel() {
        ScriptExecution row = runningRow(EXECUTION_ID);   // scheduleId null
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        verify(deviceOnlineDispatchRepository, never()).findByTenantIdAndMachineIdAndScheduleId(any(), any(), any());
        verify(deviceOnlineDispatchRepository, never()).save(any(DeviceFirstOnlineDispatch.class));
    }

    @Test
    @DisplayName("handle: no sentinel for (machine, schedule) → nothing to flip, no save")
    void handle_noSentinel_doesNotSave() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setScheduleId(SCHEDULE_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));
        when(deviceOnlineDispatchRepository.findByTenantIdAndMachineIdAndScheduleId(TENANT_ID, MACHINE_ID, SCHEDULE_ID))
                .thenReturn(Optional.empty());

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        verify(deviceOnlineDispatchRepository, never()).save(any(DeviceFirstOnlineDispatch.class));
    }

    @Test
    @DisplayName("handle: sentinel already PROCESSED (or not DISPATCHED) → guarded, no save")
    void handle_sentinelNotDispatched_doesNotSave() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setScheduleId(SCHEDULE_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));
        DeviceFirstOnlineDispatch sentinel = DeviceFirstOnlineDispatch.builder()
                .tenantId(TENANT_ID).machineId(MACHINE_ID).scheduleId(SCHEDULE_ID)
                .status(DeviceOnlineDispatchStatus.PROCESSED).build();
        when(deviceOnlineDispatchRepository.findByTenantIdAndMachineIdAndScheduleId(TENANT_ID, MACHINE_ID, SCHEDULE_ID))
                .thenReturn(Optional.of(sentinel));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        verify(deviceOnlineDispatchRepository, never()).save(any(DeviceFirstOnlineDispatch.class));
    }

    @Test
    @DisplayName("handle: SCHEDULED source survives the RUNNING→SUCCESS transition (regression: source must not be dropped on completion)")
    void handle_success_preservesScheduledSource() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setSource(ExecutionSource.SCHEDULED);
        row.setScheduleId("sched-99");
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(captor.getValue().getSource()).isEqualTo(ExecutionSource.SCHEDULED);
    }

    @Test
    @DisplayName("handle: package-install row → completed counter carries source and manager, so the software-management board can filter it")
    void handle_packageInstallRow_countsCompletedBySourceAndManager() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setSource(ExecutionSource.PACKAGE_INSTALLATION);
        row.setPackageManager(PackageManagerType.BREW);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 1, false, null, 42L, "", "Error: No available formula"), new IntegratedToolEnrichedData());

        assertThat(meterRegistry.get(COMPLETED_COUNTER)
                .tags("kind", "script", "status", "FAILED", "source", "PACKAGE_INSTALLATION", "manager", "BREW",
                        "reason", "SYSTEM_SCRIPT_ERROR")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("handle: non-zero exitCode with no failure reason → SCRIPT_ERROR, no reason, counted as SCRIPT_ERROR")
    void handle_nonZeroExit_transitionsRowToScriptError() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 1, false, null, null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SCRIPT_ERROR);
        assertThat(captor.getValue().getFailureReason()).isNull();
        assertThat(meterRegistry.get(COMPLETED_COUNTER).tags("kind", "script", "status", "SCRIPT_ERROR", "reason", "NONE")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("handle: the agent's failure_reason → FAILED with that reason, even though the exit code is the script's")
    void handle_agentFailureReason_transitionsRowToFailedWithReason() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWithReason(EXECUTION_ID, 85, "NO_USER_SESSION"), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(captor.getValue().getFailureReason()).isEqualTo(ExecutionFailureReason.NO_USER_SESSION);
        assertThat(meterRegistry.get(COMPLETED_COUNTER).tags("status", "FAILED", "reason", "NO_USER_SESSION")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("handle: a failure_reason this backend does not know → FAILED / UNKNOWN, not a dropped result")
    void handle_unknownAgentFailureReason_transitionsRowToUnknown() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWithReason(EXECUTION_ID, 85, "SOMETHING_NEWER"), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(captor.getValue().getFailureReason()).isEqualTo(ExecutionFailureReason.UNKNOWN);
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionFailureReason.class, names = {"NO_ACK", "NO_AGENT_RESULT"})
    @DisplayName("handle: a real result after a watchdog verdict overrides it and re-aggregates the schedule header")
    void handle_lateResultAfterWatchdogVerdict_overridesIt(ExecutionFailureReason verdict) {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setScheduleId(SCHEDULE_ID);
        row.setStatus(ExecutionStatus.FAILED);
        row.setFailureReason(verdict);
        row.setTimedOut(true);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(captor.getValue().getFailureReason()).isNull();
        assertThat(captor.getValue().getTimedOut()).isFalse();
        verify(scheduleScriptExecutionAggregator).aggregate(TENANT_ID, EXECUTION_ID);
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionFailureReason.class, names = {"NO_ACK", "NO_AGENT_RESULT"}, mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("handle: a FAILED row whose reason is not a watchdog verdict stays final")
    void handle_failedWithAgentReason_doesNotOverwrite(ExecutionFailureReason reason) {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setStatus(ExecutionStatus.FAILED);
        row.setFailureReason(reason);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, null, null, null), new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionStatus.class, names = {"SUCCESS", "SCRIPT_ERROR"})
    @DisplayName("handle: SUCCESS and SCRIPT_ERROR stay final, a duplicate frame does not overwrite them")
    void handle_settledByAgent_doesNotOverwrite(ExecutionStatus settled) {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setStatus(settled);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, null, null, null), new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository, never()).save(any());
    }

    @Test
    @DisplayName("handle: exit 0 with the agent's output-truncation marker in error → SUCCESS, truncation is not a failure")
    void handle_truncationMarker_isSuccess() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, "output truncated: exceeded transport size limit", null, null, null),
                new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
    }

    @Test
    @DisplayName("handle: software row exits non-zero → FAILED / SYSTEM_SCRIPT_ERROR even when its source is not a package one")
    void handle_softwareActionRow_isSystemOwned() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setSoftwareAction(SoftwareAction.INSTALL);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 2, false, null, null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(captor.getValue().getFailureReason()).isEqualTo(ExecutionFailureReason.SYSTEM_SCRIPT_ERROR);
    }

    @Test
    @DisplayName("handle: timedOut=true → FAILED / AGENT_TIMED_OUT even with null/zero exitCode")
    void handle_timedOut_transitionsRowToFailing() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, null, true, null, null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(captor.getValue().getFailureReason()).isEqualTo(ExecutionFailureReason.AGENT_TIMED_OUT);
        assertThat(captor.getValue().getTimedOut()).isTrue();
    }

    @Test
    @DisplayName("handle: an agent without failure_reason, exit 85 with a launch error → FAILED / COULD_NOT_LAUNCH, error kept")
    void handle_legacyLaunchError_transitionsRowToCouldNotLaunch() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 85, false, "SHELL_UNAVAILABLE", null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(captor.getValue().getFailureReason()).isEqualTo(ExecutionFailureReason.COULD_NOT_LAUNCH);
        assertThat(captor.getValue().getError()).isEqualTo("SHELL_UNAVAILABLE");
    }

    @Test
    @DisplayName("handle: row already in terminal status (watchdog won the race) → save NOT called, row left as-is")
    void handle_alreadyTerminal_doesNotOverwrite() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setStatus(ExecutionStatus.FAILED);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, null, null, null), new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository, never()).save(any());
        assertThat(meterRegistry.find(COMPLETED_COUNTER).counter()).isNull();
        verifyNoInteractions(streamAudit);
    }

    @Test
    @DisplayName("handle: no Execution row found → save NOT called, no exception (Kafka consumer keeps moving)")
    void handle_rowMissing_skipsSaveQuietly() {
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.empty());

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, null, null, null), new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository, never()).save(any());
    }

    @Test
    @DisplayName("handle: stdout/stderr exceeding MAX_OUTPUT_BYTES are truncated; *Truncated flags set true")
    void handle_truncatesLargeStdoutAndStderr() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        String huge = "x".repeat(ScriptExecution.MAX_OUTPUT_BYTES + 1024);
        handler.handle(messageWith(EXECUTION_ID, 0, false, null, null, huge, huge), new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        ScriptExecution saved = captor.getValue();
        assertThat(saved.getStdout().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(ScriptExecution.MAX_OUTPUT_BYTES);
        assertThat(saved.getStdoutTruncated()).isTrue();
        assertThat(saved.getStderr().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(ScriptExecution.MAX_OUTPUT_BYTES);
        assertThat(saved.getStderrTruncated()).isTrue();
    }

    @Test
    @DisplayName("handle: missing executionId in payload → repo NOT touched, no exception")
    void handle_missingExecutionId_skipsQuietly() {
        DeserializedDebeziumMessage message = new DeserializedDebeziumMessage();
        message.setTenantId(TENANT_ID);
        ObjectNode after = mapper.createObjectNode().put("exitCode", 0);
        DebeziumMessage.Payload<tools.jackson.databind.JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);
        message.setPayload(payload);

        handler.handle(message, new IntegratedToolEnrichedData());

        verifyNoInteractions(scriptExecutionRepository);
    }

    @Test
    @DisplayName("handle: NO tenantId (stream enrichment can't resolve it) → row still matched by (machineId, executionId, scriptId) and transitioned — the fix that stops watchdog false-FAILEDs")
    void handle_noTenantId_stillMatchesAndTransitions() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        DeserializedDebeziumMessage message = new DeserializedDebeziumMessage();
        ObjectNode after = mapper.createObjectNode()
                .put("executionId", EXECUTION_ID)
                .put("machineId", MACHINE_ID)
                .put("scriptId", SCRIPT_ID)
                .put("exitCode", 0);
        DebeziumMessage.Payload<tools.jackson.databind.JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);
        message.setPayload(payload);
        // tenantId intentionally NOT set — mirrors the stream consumer context.

        handler.handle(message, new IntegratedToolEnrichedData());

        ArgumentCaptor<ScriptExecution> captor = ArgumentCaptor.forClass(ScriptExecution.class);
        verify(scriptExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
    }

    @Test
    @DisplayName("handle: missing machineId in payload → repo NOT touched (batch lookup is per-machine under shared executionId)")
    void handle_missingMachineId_skipsQuietly() {
        DeserializedDebeziumMessage message = new DeserializedDebeziumMessage();
        message.setTenantId(TENANT_ID);
        ObjectNode after = mapper.createObjectNode().put("executionId", EXECUTION_ID);
        DebeziumMessage.Payload<tools.jackson.databind.JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);
        message.setPayload(payload);

        handler.handle(message, new IntegratedToolEnrichedData());

        verifyNoInteractions(scriptExecutionRepository);
    }

    @Test
    @DisplayName("handle: result carrying scriptId correlates on (machineId, executionId, scriptId) — the only unambiguous key when a schedule run shares one executionId across scripts")
    void handle_withScriptId_correlatesOnScriptId() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, "script-b"))
                .thenReturn(Optional.of(row));

        DeserializedDebeziumMessage message = messageWith(EXECUTION_ID, 0, false, null, 5L, "ok", "");
        ((ObjectNode) message.getPayload().getAfter()).put("scriptId", "script-b");

        handler.handle(message, new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository).findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, "script-b");
        // Must NOT fall back to the ambiguous two-field lookup when scriptId is present.
        verify(scriptExecutionRepository, never()).findByMachineIdAndExecutionId(any(), any());
        verify(scriptExecutionRepository).save(any(ScriptExecution.class));
    }

    @Test
    @DisplayName("handle: ad-hoc row (no scheduleId) → leaf saved, aggregator NEVER called — nothing to roll up")
    void handle_adHocRow_skipsAggregator() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setScheduleId(null);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 5L, "ok", ""), new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository).save(any(ScriptExecution.class));
        verifyNoInteractions(scheduleScriptExecutionAggregator);
    }

    @Test
    @DisplayName("handle: schedule row (scheduleId set) → after leaf save, aggregator invoked with (tenantId, executionId) read from the row")
    void handle_scheduleRow_invokesAggregator() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setScheduleId("sched-99");
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, 5L, "ok", ""), new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository).save(any(ScriptExecution.class));
        // From the row, NOT the wire — the leaf's persisted (tenantId, executionId) is the source of truth.
        verify(scheduleScriptExecutionAggregator).aggregate(TENANT_ID, EXECUTION_ID);
    }

    @Test
    @DisplayName("handle: schedule row already terminal → leaf save skipped BUT aggregator STILL invoked — recovery path for a prior aggregate() failure (Kafka retry reconciles the header)")
    void handle_scheduleRowAlreadyTerminal_stillAggregates() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setScheduleId("sched-99");
        row.setStatus(ExecutionStatus.FAILED);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, null, null, null), new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository, never()).save(any());   // row already terminal — no leaf write
        // Aggregator IS called: it is idempotent (short-circuits on any RUNNING leaf, atomic
        // conditional-update on all-terminal), and this is our recovery from a prior aggregate()
        // that threw AFTER the leaf save succeeded on a previous delivery of the same Kafka msg.
        verify(scheduleScriptExecutionAggregator).aggregate(TENANT_ID, EXECUTION_ID);
    }

    @Test
    @DisplayName("handle: ad-hoc row already terminal → save skipped AND aggregator not invoked (nothing to roll up)")
    void handle_adHocRowAlreadyTerminal_noAggregator() {
        ScriptExecution row = runningRow(EXECUTION_ID);
        row.setScheduleId(null);
        row.setStatus(ExecutionStatus.FAILED);
        when(scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId(MACHINE_ID, EXECUTION_ID, SCRIPT_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(EXECUTION_ID, 0, false, null, null, null, null), new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository, never()).save(any());
        verifyNoInteractions(scheduleScriptExecutionAggregator);
    }

    @Test
    @DisplayName("handle: missing scriptId (broken/legacy message) → repo NOT touched, no exception — the agent always echoes scriptId")
    void handle_missingScriptId_skipsQuietly() {
        DeserializedDebeziumMessage message = new DeserializedDebeziumMessage();
        message.setTenantId(TENANT_ID);
        ObjectNode after = mapper.createObjectNode()
                .put("executionId", EXECUTION_ID)
                .put("machineId", MACHINE_ID)
                .put("exitCode", 0);
        DebeziumMessage.Payload<tools.jackson.databind.JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);
        message.setPayload(payload);

        handler.handle(message, new IntegratedToolEnrichedData());

        verify(scriptExecutionRepository, never()).findByMachineIdAndExecutionIdAndScriptId(any(), any(), any());
        verify(scriptExecutionRepository, never()).save(any());
    }

    private DeserializedDebeziumMessage messageWith(String executionId,
                                                    Integer exitCode,
                                                    Boolean timedOut,
                                                    String error,
                                                    Long executionTimeMs,
                                                    String stdout,
                                                    String stderr) {
        ObjectNode after = mapper.createObjectNode();
        after.put("executionId", executionId);
        after.put("machineId", MACHINE_ID);
        after.put("scriptId", SCRIPT_ID);
        if (exitCode != null) after.put("exitCode", exitCode);
        if (timedOut != null) after.put("timedOut", timedOut);
        if (error != null) after.put("error", error);
        if (executionTimeMs != null) after.put("executionTimeMs", executionTimeMs);
        if (stdout != null) after.put("stdout", stdout);
        if (stderr != null) after.put("stderr", stderr);

        DebeziumMessage.Payload<tools.jackson.databind.JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);

        DeserializedDebeziumMessage message = new DeserializedDebeziumMessage();
        message.setTenantId(TENANT_ID);
        message.setPayload(payload);
        return message;
    }

    private DeserializedDebeziumMessage messageWithReason(String executionId, Integer exitCode, String failureReason) {
        DeserializedDebeziumMessage message = messageWith(executionId, exitCode, false, null, null, null, null);
        ((ObjectNode) message.getPayload().getAfter()).put("failureReason", failureReason);
        return message;
    }

    private static ScriptExecution runningRow(String executionId) {
        return ScriptExecution.builder()
                .id("doc-" + executionId)
                .tenantId(TENANT_ID)
                .executionId(executionId)
                .scriptId("script-1")
                .machineId(MACHINE_ID)
                .privilegeLevel(PrivilegeLevel.ADMIN)
                .status(ExecutionStatus.RUNNING)
                .dispatchedAt(Instant.now())
                .statusChangedAt(Instant.now())
                .build();
    }
}
