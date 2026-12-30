package com.openframe.client.service.rmm.watchdog;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.data.document.audit.AuditSystemActor;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.repository.rmm.CommandExecutionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommandExecutionWatchdogServiceTest {

    private static final Instant CHECK_BEFORE = Instant.parse("2026-12-23T09:58:00Z");
    private static final Instant LONG_AGO = Instant.parse("2026-12-23T09:00:00Z");
    private static final Instant RECENTLY = Instant.parse("2026-12-23T09:57:00Z");

    @Mock private CommandExecutionRepository commandExecutionRepository;
    @Mock private ExecutionTimeLimit executionTimeLimit;
    @Mock private AgentAudit agentAudit;

    @InjectMocks private CommandExecutionWatchdogService commandExecutionWatchdogService;

    @Test
    void markStuckExecutionsAsFailed_oneOverItsLimit_onlyThatOneFailedAndStoredAsNoAnswer() {
        CommandExecution stuck = command("machine-1", ExecutionStatus.QUEUED, LONG_AGO);
        CommandExecution stillInTime = command("machine-2", ExecutionStatus.RUNNING, RECENTLY);
        when(executionTimeLimit.latestDispatchToCheck(any())).thenReturn(CHECK_BEFORE);
        when(commandExecutionRepository.findByStatusInAndDispatchedAtBefore(
                List.of(ExecutionStatus.QUEUED, ExecutionStatus.RUNNING), CHECK_BEFORE))
                .thenReturn(List.of(stuck, stillInTime));
        when(executionTimeLimit.isExceeded(eq(LONG_AGO), eq(300), any())).thenReturn(true);
        when(executionTimeLimit.isExceeded(eq(RECENTLY), eq(300), any())).thenReturn(false);
        when(executionTimeLimit.exceededError(300)).thenReturn("No result received");
        when(executionTimeLimit.noAnswerReason(300)).thenReturn("No answer in 5 minutes");
        when(commandExecutionRepository.expireWithoutAgentResult(eq(stuck.getId()), any(), eq("No result received")))
                .thenReturn(1L);

        commandExecutionWatchdogService.markStuckExecutionsAsFailed();

        assertThat(stillInTime.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(stuck)
                .extracting(CommandExecution::getStatus, CommandExecution::getFailureReason,
                        CommandExecution::getTimedOut, CommandExecution::getError)
                .containsExactly(ExecutionStatus.FAILED, ExecutionFailureReason.NO_AGENT_RESULT, true,
                        "No result received");
        assertThat(stuck.getFinishedAt()).isNotNull().isEqualTo(stuck.getStatusChangedAt());
        verify(agentAudit).recordRunExpired(stuck, AuditSystemActor.COMMAND_EXECUTION_WATCHDOG,
                "No answer in 5 minutes");
    }

    @Test
    void markStuckExecutionsAsFailed_resultAlreadyPersisted_skipsExpiryAudit() {
        CommandExecution stuck = command("machine-1", ExecutionStatus.RUNNING, LONG_AGO);
        when(executionTimeLimit.latestDispatchToCheck(any())).thenReturn(CHECK_BEFORE);
        when(commandExecutionRepository.findByStatusInAndDispatchedAtBefore(
                List.of(ExecutionStatus.QUEUED, ExecutionStatus.RUNNING), CHECK_BEFORE))
                .thenReturn(List.of(stuck));
        when(executionTimeLimit.isExceeded(eq(LONG_AGO), eq(300), any())).thenReturn(true);
        when(executionTimeLimit.exceededError(300)).thenReturn("No result received");
        when(commandExecutionRepository.expireWithoutAgentResult(eq(stuck.getId()), any(), eq("No result received")))
                .thenReturn(0L);

        commandExecutionWatchdogService.markStuckExecutionsAsFailed();

        assertThat(stuck.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        verifyNoInteractions(agentAudit);
    }

    private static CommandExecution command(String machineId, ExecutionStatus status, Instant dispatchedAt) {
        return CommandExecution.builder()
                .id(machineId + "-row")
                .executionId("execution-1")
                .machineId(machineId)
                .status(status)
                .timeoutSeconds(300)
                .dispatchedAt(dispatchedAt)
                .build();
    }
}
