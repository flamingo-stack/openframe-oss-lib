package com.openframe.api.service.rmm;

import com.openframe.api.dto.command.BatchRunCommandInput;
import com.openframe.api.dto.command.CancelExecutionInput;
import com.openframe.api.dto.command.RunCommandInput;
import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.command.CommandDispatchService;
import com.openframe.api.service.rmm.command.CommandExecutionService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.nats.rmm.model.CancelMessage;
import com.openframe.data.nats.rmm.model.CommandMessage;
import com.openframe.data.nats.rmm.publisher.CommandNatsPublisher;
import com.openframe.data.repository.rmm.CommandExecutionRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommandDispatchServiceTest {

    private static final String MACHINE_ID = "machine-abc";
    private static final String INITIATED_BY = "user-mr-anderson";

    @Mock
    private CommandNatsPublisher commandNatsPublisher;
    @Mock
    private DeviceService deviceService;
    @Mock
    private CommandExecutionService commandExecutionService;
    @Mock
    private TestRunPolicy testRunPolicy;
    @Mock
    private ScriptExecutionRepository scriptExecutionRepository;
    @Mock
    private CommandExecutionRepository commandExecutionRepository;
    @Mock
    private ApiAudit apiAudit;

    @InjectMocks
    private CommandDispatchService commandDispatchService;

    private RunCommandInput input;

    @BeforeEach
    void setUp() {
        input = new RunCommandInput();
        input.setMachineId(MACHINE_ID);
        input.setShell(ScriptShell.BASH);
        input.setCommand("df -h");
        input.setPrivilegeLevel(PrivilegeLevel.ADMIN);
    }

    @Test
    @DisplayName("runCommand: a non-existent machine is rejected (DeviceNotFoundException) and nothing is published")
    void runCommand_rejectsUnknownMachine() {
        doThrow(new DeviceNotFoundException("Machine not found: " + MACHINE_ID))
                .when(deviceService).verifyDispatchable(MACHINE_ID);

        assertThatThrownBy(() -> commandDispatchService.runCommand(input, INITIATED_BY))
                .isInstanceOf(DeviceNotFoundException.class);

        verifyNoInteractions(commandNatsPublisher);
    }

    @Test
    @DisplayName("runCommand: a machine in PENDING_DELETION is rejected (BadRequestException) — no publish")
    void runCommand_rejectsPendingDeletionMachine() {
        doThrow(new BadRequestException(
                "Machine is not in a dispatchable state (must be ONLINE or OFFLINE): " + MACHINE_ID))
                .when(deviceService).verifyDispatchable(MACHINE_ID);

        assertThatThrownBy(() -> commandDispatchService.runCommand(input, INITIATED_BY))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("dispatchable state");

        verifyNoInteractions(commandNatsPublisher);
    }

    @Test
    @DisplayName("runCommand: generates a non-blank executionId, publishes to the target machine with the agent-shaped payload, and returns the same executionId")
    void runCommand_publishesAndReturnsExecutionId() {
        DispatchResponse response = commandDispatchService.runCommand(input, INITIATED_BY);

        assertThat(response.getExecutionId()).isNotBlank();

        ArgumentCaptor<CommandMessage> captor = ArgumentCaptor.forClass(CommandMessage.class);
        verify(commandNatsPublisher).publishCommand(eq(MACHINE_ID), captor.capture());
        CommandMessage sent = captor.getValue();
        assertThat(sent.getExecutionId()).isEqualTo(response.getExecutionId());
        assertThat(sent.getCode()).isEqualTo("df -h");
        assertThat(sent.getShell()).isEqualTo(ScriptShell.BASH);
        assertThat(sent.getPrivilegeLevel()).isEqualTo(PrivilegeLevel.ADMIN);
        assertThat(sent.getTimeout()).isNull();   // not provided → agent default
    }

    @Test
    @DisplayName("runCommand: a regular run stays pure transport — no execution row is recorded")
    void runCommand_regularRunPersistsNothing() {
        commandDispatchService.runCommand(input, INITIATED_BY);

        verifyNoInteractions(commandExecutionService);
    }

    @Test
    @DisplayName("runCommand: a test run records its row under the published executionId, so its result can be kept out of the logs")
    void runCommand_testRunRecordsRowUnderPublishedExecutionId() {
        when(testRunPolicy.isTestRun()).thenReturn(true);

        DispatchResponse response = commandDispatchService.runCommand(input, INITIATED_BY);

        verify(commandExecutionService).createBatch(response.getExecutionId(), "df -h", ScriptShell.BASH,
                List.of(MACHINE_ID), PrivilegeLevel.ADMIN, null, INITIATED_BY);
        ArgumentCaptor<CommandMessage> captor = ArgumentCaptor.forClass(CommandMessage.class);
        verify(commandNatsPublisher).publishCommand(eq(MACHINE_ID), captor.capture());
        assertThat(captor.getValue().getExecutionId()).isEqualTo(response.getExecutionId());
    }

    @Test
    @DisplayName("runCommand: forwards the privilegeLevel (USER vs ADMIN) verbatim — the wire payload reflects exactly what the dashboard declared, not a backend default")
    void runCommand_forwardsPrivilegeLevelVerbatim() {
        input.setPrivilegeLevel(PrivilegeLevel.USER);

        commandDispatchService.runCommand(input, INITIATED_BY);

        ArgumentCaptor<CommandMessage> captor = ArgumentCaptor.forClass(CommandMessage.class);
        verify(commandNatsPublisher).publishCommand(eq(MACHINE_ID), captor.capture());
        // Re-asserts both sides of the enum so the dispatch path can't silently
        // collapse to a single value (e.g. always ADMIN) without breaking this test.
        assertThat(captor.getValue().getPrivilegeLevel()).isEqualTo(PrivilegeLevel.USER);
    }

    @Test
    @DisplayName("runCommand: forwards optional timeout verbatim — it is NOT massaged by the backend")
    void runCommand_forwardsOptionalFieldsVerbatim() {
        input.setTimeoutSeconds(90);

        commandDispatchService.runCommand(input, INITIATED_BY);

        ArgumentCaptor<CommandMessage> captor = ArgumentCaptor.forClass(CommandMessage.class);
        verify(commandNatsPublisher).publishCommand(eq(MACHINE_ID), captor.capture());
        CommandMessage sent = captor.getValue();
        assertThat(sent.getTimeout()).isEqualTo(90);
    }

    @Test
    @DisplayName("runCommand: each invocation generates a distinct executionId (no global state leakage)")
    void runCommand_generatesDistinctExecutionIds() {
        String firstId = commandDispatchService.runCommand(input, INITIATED_BY).getExecutionId();
        String secondId = commandDispatchService.runCommand(input, INITIATED_BY).getExecutionId();
        String thirdId = commandDispatchService.runCommand(input, INITIATED_BY).getExecutionId();

        assertThat(List.of(firstId, secondId, thirdId)).doesNotHaveDuplicates();
        verify(commandNatsPublisher, times(3))
                .publishCommand(eq(MACHINE_ID), any(CommandMessage.class));
    }

    @Test
    @DisplayName("cancelExecution: publishes a CancelMessage carrying the supplied executionId to the target machine, and echoes the executionId back")
    void cancelExecution_publishesCancelAndEchoesExecutionId() {
        runsTheCancel();
        CancelExecutionInput cancelInput = new CancelExecutionInput();
        cancelInput.setMachineId(MACHINE_ID);
        cancelInput.setExecutionId("exec-abc-123");

        DispatchResponse response = commandDispatchService.cancelExecution(cancelInput);

        assertThat(response.getExecutionId()).isEqualTo("exec-abc-123");

        ArgumentCaptor<CancelMessage> captor = ArgumentCaptor.forClass(CancelMessage.class);
        verify(commandNatsPublisher).publishCancel(eq(MACHINE_ID), captor.capture());
        assertThat(captor.getValue().getExecutionId()).isEqualTo("exec-abc-123");
    }

    @Test
    void cancelExecution_doesNotPublishToAnInaccessibleMachine() {
        runsTheCancel();
        CancelExecutionInput cancelInput = new CancelExecutionInput();
        cancelInput.setMachineId(MACHINE_ID);
        cancelInput.setExecutionId("exec-abc-123");
        doThrow(new DeviceNotFoundException("Device not found: " + MACHINE_ID))
                .when(deviceService).verifyExists(MACHINE_ID);

        assertThatThrownBy(() -> commandDispatchService.cancelExecution(cancelInput))
                .isInstanceOf(DeviceNotFoundException.class);
        verifyNoInteractions(commandNatsPublisher);
    }

    @Test
    void cancelExecution_recordsTheCancelAgainstThatMachinesExecutionRow() {
        CancelExecutionInput cancelInput = new CancelExecutionInput();
        cancelInput.setMachineId(MACHINE_ID);
        cancelInput.setExecutionId("exec-abc-123");
        when(scriptExecutionRepository.findAllByMachineIdAndExecutionId(MACHINE_ID, "exec-abc-123"))
                .thenReturn(List.of(ScriptExecution.builder().id("row-1").build()));

        commandDispatchService.cancelExecution(cancelInput);

        assertThat(cancelledRowId()).isEqualTo("row-1");
    }

    @Test
    void cancelExecution_commandRun_recordsTheCancelAgainstTheCommandRow() {
        CancelExecutionInput cancelInput = new CancelExecutionInput();
        cancelInput.setMachineId(MACHINE_ID);
        cancelInput.setExecutionId("exec-abc-123");
        when(commandExecutionRepository.findByMachineIdAndExecutionId(MACHINE_ID, "exec-abc-123"))
                .thenReturn(Optional.of(CommandExecution.builder().id("command-row-1").build()));

        commandDispatchService.cancelExecution(cancelInput);

        assertThat(cancelledRowId()).isEqualTo("command-row-1");
    }

    @Test
    @DisplayName("cancelExecution: does NOT generate a new executionId — it relays the one supplied by the caller verbatim")
    void cancelExecution_doesNotGenerateNewExecutionId() {
        runsTheCancel();
        CancelExecutionInput cancelInput = new CancelExecutionInput();
        cancelInput.setMachineId(MACHINE_ID);
        cancelInput.setExecutionId("exec-original-id");

        commandDispatchService.cancelExecution(cancelInput);
        commandDispatchService.cancelExecution(cancelInput);

        ArgumentCaptor<CancelMessage> captor = ArgumentCaptor.forClass(CancelMessage.class);
        verify(commandNatsPublisher, times(2)).publishCancel(eq(MACHINE_ID), captor.capture());
        // Both cancel publishes carry the same caller-supplied id — service does not mint anything new.
        assertThat(captor.getAllValues()).extracting(CancelMessage::getExecutionId)
                .containsExactly("exec-original-id", "exec-original-id");
    }

    @Test
    @DisplayName("cancelExecution: does NOT call publishCommand — runCommand and cancelExecution take different NATS paths (separate subjects)")
    void cancelExecution_doesNotPublishCommand() {
        runsTheCancel();
        CancelExecutionInput cancelInput = new CancelExecutionInput();
        cancelInput.setMachineId(MACHINE_ID);
        cancelInput.setExecutionId("exec-abc-123");

        commandDispatchService.cancelExecution(cancelInput);

        verify(commandNatsPublisher).publishCancel(eq(MACHINE_ID), any(CancelMessage.class));
        verify(commandNatsPublisher, org.mockito.Mockito.never())
                .publishCommand(any(), any());
    }

    private void runsTheCancel() {
        when(apiAudit.cancelExecution(any(), any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<DispatchResponse>>getArgument(3).get());
    }

    @SuppressWarnings("unchecked")
    private String cancelledRowId() {
        ArgumentCaptor<Supplier<String>> rowId = ArgumentCaptor.forClass(Supplier.class);
        verify(apiAudit).cancelExecution(eq(MACHINE_ID), eq("exec-abc-123"), rowId.capture(), any());
        return rowId.getValue().get();
    }

    private BatchRunCommandInput batchInput(List<String> machineIds) {
        BatchRunCommandInput in = new BatchRunCommandInput();
        in.setMachineIds(machineIds);
        in.setShell(ScriptShell.BASH);
        in.setCommand("uptime");
        in.setPrivilegeLevel(PrivilegeLevel.ADMIN);
        in.setTimeoutSeconds(30);
        return in;
    }

    @Test
    @DisplayName("batchRunCommand: batch-inserts ONE PENDING row per machine (shared executionId, per-row machineId), then fans the same executionId out to each machine, and returns it")
    @SuppressWarnings("unchecked")
    void batchRunCommand_persistsPendingThenFansOut() {
        List<String> machines = List.of("machine-1", "machine-2", "machine-3");

        DispatchResponse response = commandDispatchService.batchRunCommand(batchInput(machines), INITIATED_BY);

        assertThat(response.getExecutionId()).isNotBlank();

        // The batch is persisted via the execution service (RUNNING rows, tenant-scoped),
        // carrying the shared executionId + command/shell/privilege/timeout + initiatedBy.
        verify(commandExecutionService).createBatch(
                eq(response.getExecutionId()), eq("uptime"), eq(ScriptShell.BASH),
                eq(machines), eq(PrivilegeLevel.ADMIN), eq(30), eq(INITIATED_BY));

        // One publish per machine — every published payload must carry the FULL wire contract
        // (executionId, code, shell, privilegeLevel, timeout), not just executionId+code, so a
        // regression that drops any wire field on the way to NATS would break the test.
        ArgumentCaptor<CommandMessage> msgCaptor = ArgumentCaptor.forClass(CommandMessage.class);
        for (String id : machines) {
            verify(commandNatsPublisher).publishCommand(eq(id), msgCaptor.capture());
        }
        assertThat(msgCaptor.getAllValues())
                .allSatisfy(m -> {
                    assertThat(m.getExecutionId()).isEqualTo(response.getExecutionId());
                    assertThat(m.getCode()).isEqualTo("uptime");
                    assertThat(m.getShell()).isEqualTo(ScriptShell.BASH);
                    assertThat(m.getPrivilegeLevel()).isEqualTo(PrivilegeLevel.ADMIN);
                    assertThat(m.getTimeout()).isEqualTo(30);
                });
    }

    @Test
    @DisplayName("batchRunCommand: rows are saved BEFORE the first NATS publish — never in flight without a durable record")
    void batchRunCommand_savesBeforePublishing() {
        commandDispatchService.batchRunCommand(batchInput(List.of("machine-1")), INITIATED_BY);

        InOrder order = inOrder(commandExecutionService, commandNatsPublisher);
        order.verify(commandExecutionService).createBatch(any(), any(), any(),
                org.mockito.ArgumentMatchers.anyList(), any(), any(), any());
        order.verify(commandNatsPublisher).publishCommand(eq("machine-1"), any(CommandMessage.class));
    }

    @Test
    @DisplayName("batchRunCommand: duplicate machineIds collapse to one row / one publish — the (machineId, executionId) key stays unique")
    @SuppressWarnings("unchecked")
    void batchRunCommand_dedupsMachineIds() {
        commandDispatchService.batchRunCommand(batchInput(List.of("machine-1", "machine-1")), INITIATED_BY);

        verify(commandExecutionService).createBatch(any(), any(), any(),
                eq(List.of("machine-1")), any(), any(), any());
        verify(commandNatsPublisher).publishCommand(eq("machine-1"), any(CommandMessage.class));
    }

    @Test
    @DisplayName("batchRunCommand: an unknown machine rejects the whole batch — nothing is persisted and nothing is published")
    void batchRunCommand_rejectsUnknownMachineBeforeAnySideEffect() {
        doThrow(new DeviceNotFoundException("Machine not found: machine-missing"))
                .when(deviceService).verifyDispatchable(org.mockito.ArgumentMatchers.anyList());

        assertThatThrownBy(() ->
                commandDispatchService.batchRunCommand(batchInput(List.of("machine-1", "machine-missing")), INITIATED_BY))
                .isInstanceOf(DeviceNotFoundException.class);

        verifyNoInteractions(commandExecutionService);
        verifyNoInteractions(commandNatsPublisher);
    }

    @Test
    @DisplayName("batchRunCommand: any PENDING_DELETION target rejects the whole batch — no half-dispatch")
    void batchRunCommand_rejectsBatchWithPendingDeletionMachine() {
        doThrow(new BadRequestException(
                "Machine is not in a dispatchable state (must be ONLINE or OFFLINE): machine-decom"))
                .when(deviceService).verifyDispatchable(org.mockito.ArgumentMatchers.anyList());

        assertThatThrownBy(() ->
                commandDispatchService.batchRunCommand(batchInput(List.of("machine-1", "machine-decom")), INITIATED_BY))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("dispatchable state");

        verifyNoInteractions(commandExecutionService);
        verifyNoInteractions(commandNatsPublisher);
    }

}
