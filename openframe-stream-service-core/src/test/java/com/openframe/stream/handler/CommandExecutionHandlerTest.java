package com.openframe.stream.handler;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.model.enums.Destination;
import com.openframe.data.model.enums.EventHandlerType;
import com.openframe.data.repository.rmm.CommandExecutionRepository;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.audit.StreamAudit;
import com.openframe.stream.handler.rmm.CommandExecutionHandler;
import com.openframe.stream.metrics.RmmExecutionMetrics;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import com.openframe.stream.service.rmm.ExecutionOutcomeClassifier;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
class CommandExecutionHandlerTest {

    private static final String EXECUTION_ID = "exec-1";
    private static final String MACHINE_ID = "machine-42";
    private static final String COMPLETED_COUNTER = "openframe.rmm.execution.completed";

    @Mock
    private CommandExecutionRepository commandExecutionRepository;
    @Mock
    private StreamAudit streamAudit;

    private CommandExecutionHandler handler;
    private final ObjectMapper mapper = new JsonMapper();
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    @BeforeEach
    void setUp() {
        handler = new CommandExecutionHandler(commandExecutionRepository, new RmmExecutionMetrics(meterRegistry),
                new ExecutionOutcomeClassifier(true), streamAudit);
    }

    @Test
    @DisplayName("getDestination is MONGO_COMMAND_HISTORY — the routing key for the batch-command write-back")
    void getDestination_isMongoCommandHistory() {
        assertThat(handler.getDestination()).isEqualTo(Destination.MONGO_COMMAND_HISTORY);
        assertThat(handler.getType()).isEqualTo(EventHandlerType.COMMON_TYPE);
    }

    @Test
    @DisplayName("handle: RUNNING row + exit 0 + no timeout + no error → SUCCESS; result fields copied verbatim, finishedAt + statusChangedAt set")
    void handle_success_transitionsRowToSuccess() {
        CommandExecution row = runningRow();
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(0, false, null, 42L, "ok\n", ""), new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        CommandExecution saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(saved.getExitCode()).isZero();
        assertThat(saved.getExecutionTimeMs()).isEqualTo(42L);
        assertThat(saved.getTimedOut()).isFalse();
        assertThat(saved.getStdout()).isEqualTo("ok\n");
        assertThat(saved.getStdoutTruncated()).isFalse();
        assertThat(saved.getFinishedAt()).isNotNull();
        assertThat(saved.getStatusChangedAt()).isNotNull();
        assertThat(meterRegistry.get(COMPLETED_COUNTER).tags("kind", "command", "status", "SUCCESS", "source", "MANUAL", "manager", "NONE").counter().count()).isEqualTo(1.0);
        verify(streamAudit).recordRunEnd(saved);
    }

    @Test
    @DisplayName("A cancelled command keeps the partial output and records cancellation as a terminal outcome")
    void handle_cancelledCommand_keepsPartialOutput() {
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(runningRow()));
        DeserializedDebeziumMessage message = messageWith(143, false, null, 42L, "partial output\n", "partial error\n");
        ((ObjectNode) message.getPayload().getAfter()).put("cancelled", true);

        handler.handle(message, new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        CommandExecution saved = captor.getValue();
        assertThat(saved.getStatus().name()).isEqualTo("CANCELLED");
        assertThat(saved.getStatus().isTerminal()).isTrue();
        assertThat(saved.getFailureReason()).isNull();
        assertThat(saved.getStdout()).isEqualTo("partial output\n");
        assertThat(saved.getStderr()).isEqualTo("partial error\n");
    }

    @Test
    @DisplayName("handle: non-zero exitCode → SCRIPT_ERROR, no reason")
    void handle_nonZeroExit_transitionsRowToScriptError() {
        CommandExecution row = runningRow();
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(1, false, null, null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SCRIPT_ERROR);
        assertThat(captor.getValue().getFailureReason()).isNull();
        assertThat(meterRegistry.get(COMPLETED_COUNTER).tags("kind", "command", "status", "SCRIPT_ERROR", "reason", "NONE")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("handle: the agent's failure_reason → FAILED with that reason")
    void handle_agentFailureReason_transitionsRowToFailedWithReason() {
        CommandExecution row = runningRow();
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));
        DeserializedDebeziumMessage message = messageWith(85, false, "spawn failed", null, null, null);
        ((ObjectNode) message.getPayload().getAfter()).put("failureReason", "COULD_NOT_LAUNCH");

        handler.handle(message, new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(captor.getValue().getFailureReason()).isEqualTo(ExecutionFailureReason.COULD_NOT_LAUNCH);
    }

    @Test
    @DisplayName("handle: a real result after a watchdog verdict overrides it")
    void handle_lateResultAfterWatchdogVerdict_overridesIt() {
        CommandExecution row = runningRow();
        row.setStatus(ExecutionStatus.FAILED);
        row.setFailureReason(ExecutionFailureReason.NO_AGENT_RESULT);
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(0, false, null, null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(captor.getValue().getFailureReason()).isNull();
    }

    @Test
    @DisplayName("handle: timedOut=true → FAILED / AGENT_TIMED_OUT even with null/zero exitCode")
    void handle_timedOut_transitionsRowToFailing() {
        CommandExecution row = runningRow();
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(null, true, null, null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(captor.getValue().getFailureReason()).isEqualTo(ExecutionFailureReason.AGENT_TIMED_OUT);
        assertThat(captor.getValue().getTimedOut()).isTrue();
    }

    @Test
    @DisplayName("handle: an agent without failure_reason, exit 85 with a launch error → FAILED / COULD_NOT_LAUNCH")
    void handle_legacyLaunchError_transitionsRowToCouldNotLaunch() {
        CommandExecution row = runningRow();
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(85, false, "SHELL_UNAVAILABLE", null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(captor.getValue().getFailureReason()).isEqualTo(ExecutionFailureReason.COULD_NOT_LAUNCH);
        assertThat(captor.getValue().getError()).isEqualTo("SHELL_UNAVAILABLE");
    }

    @Test
    @DisplayName("handle: row already terminal (watchdog/duplicate won the race) → save NOT called")
    void handle_alreadyTerminal_doesNotOverwrite() {
        CommandExecution row = runningRow();
        row.setStatus(ExecutionStatus.FAILED);
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(0, false, null, null, null, null), new IntegratedToolEnrichedData());

        verify(commandExecutionRepository, never()).save(any());
        assertThat(meterRegistry.find(COMPLETED_COUNTER).counter()).isNull();
        verifyNoInteractions(streamAudit);
    }

    @Test
    @DisplayName("A result can settle a queued command when it arrives before the acknowledgment")
    void handle_queuedRow_acceptsResultBeforeAcknowledgment() {
        CommandExecution row = runningRow();
        row.setStatus(ExecutionStatus.QUEUED);
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));

        handler.handle(messageWith(0, false, null, null, null, null), new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
    }

    @Test
    @DisplayName("handle: no CommandExecution row (ad-hoc/legacy command) → save NOT called, no exception")
    void handle_rowMissing_skipsSaveQuietly() {
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.empty());

        handler.handle(messageWith(0, false, null, null, null, null), new IntegratedToolEnrichedData());

        verify(commandExecutionRepository, never()).save(any());
    }

    @Test
    @DisplayName("handle: stdout/stderr exceeding MAX_OUTPUT_BYTES are truncated; *Truncated flags set true")
    void handle_truncatesLargeStdoutAndStderr() {
        CommandExecution row = runningRow();
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, EXECUTION_ID))
                .thenReturn(Optional.of(row));

        String huge = "x".repeat(CommandExecution.MAX_OUTPUT_BYTES + 1024);
        handler.handle(messageWith(0, false, null, null, huge, huge), new IntegratedToolEnrichedData());

        ArgumentCaptor<CommandExecution> captor = ArgumentCaptor.forClass(CommandExecution.class);
        verify(commandExecutionRepository).save(captor.capture());
        CommandExecution saved = captor.getValue();
        assertThat(saved.getStdout().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(CommandExecution.MAX_OUTPUT_BYTES);
        assertThat(saved.getStdoutTruncated()).isTrue();
        assertThat(saved.getStderr().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(CommandExecution.MAX_OUTPUT_BYTES);
        assertThat(saved.getStderrTruncated()).isTrue();
    }

    @Test
    @DisplayName("handle: missing executionId/machineId in payload → repo NOT touched, no exception")
    void handle_missingIds_skipsQuietly() {
        DeserializedDebeziumMessage message = new DeserializedDebeziumMessage();
        ObjectNode after = mapper.createObjectNode().put("exitCode", 0);   // no executionId/machineId
        DebeziumMessage.Payload<tools.jackson.databind.JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);
        message.setPayload(payload);

        handler.handle(message, new IntegratedToolEnrichedData());

        verifyNoInteractions(commandExecutionRepository);
    }

    private DeserializedDebeziumMessage messageWith(Integer exitCode,
                                                    Boolean timedOut,
                                                    String error,
                                                    Long executionTimeMs,
                                                    String stdout,
                                                    String stderr) {
        ObjectNode after = mapper.createObjectNode();
        after.put("executionId", EXECUTION_ID);
        after.put("machineId", MACHINE_ID);
        if (exitCode != null) after.put("exitCode", exitCode);
        if (timedOut != null) after.put("timedOut", timedOut);
        if (error != null) after.put("error", error);
        if (executionTimeMs != null) after.put("executionTimeMs", executionTimeMs);
        if (stdout != null) after.put("stdout", stdout);
        if (stderr != null) after.put("stderr", stderr);

        DebeziumMessage.Payload<tools.jackson.databind.JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);

        DeserializedDebeziumMessage message = new DeserializedDebeziumMessage();
        message.setPayload(payload);
        return message;
    }

    private static CommandExecution runningRow() {
        return CommandExecution.builder()
                .id("doc-" + EXECUTION_ID)
                .tenantId("tenant-1")
                .executionId(EXECUTION_ID)
                .command("uptime")
                .shell(ScriptShell.BASH)
                .machineId(MACHINE_ID)
                .privilegeLevel(PrivilegeLevel.ADMIN)
                .status(ExecutionStatus.RUNNING)
                .dispatchedAt(Instant.now())
                .statusChangedAt(Instant.now())
                .build();
    }
}
