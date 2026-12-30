package com.openframe.data.integration.repository.rmm;

import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.RmmIntegrationTestApplication;
import com.openframe.data.repository.rmm.CommandExecutionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
@Execution(CONCURRENT)
class CommandExecutionRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String AUDIT_PARENT = "audit-parent";
    private static final String AUDIT_ROOT = "audit-root";
    private final String firstExecutionId = UUID.randomUUID().toString();
    private final String secondExecutionId = UUID.randomUUID().toString();

    @Autowired
    private CommandExecutionRepository repository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @AfterEach
    void removeTestExecutions() {
        mongoTemplate.remove(Query.query(Criteria.where("executionId").in(firstExecutionId, secondExecutionId)),
                CommandExecution.class);
    }

    @Test
    @DisplayName("Given a RUNNING row, when persisted, then Mongo assigns an id and the row round-trips with its dispatch state")
    void save_assignsIdAndRoundTrips() {
        CommandExecution saved = repository.save(newRow("machine-1", firstExecutionId));

        assertThat(saved.getId()).isNotBlank();
        assertThat(saved.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(saved.getDispatchedAt()).isNotNull();
        assertThat(saved.getTenantId()).isEqualTo(TENANT_A);
    }

    @Test
    @DisplayName("An acknowledgment starts only the matching queued command and cannot reopen a finished run")
    void acknowledgeQueuedCommand_onlyTransitionsTheMatchingQueuedRow() {
        repository.save(queuedRowWithAudit());
        repository.save(rowBuilder("machine-2", firstExecutionId).status(ExecutionStatus.CANCELLED).build());
        Instant acknowledgedAt = Instant.parse("2026-12-23T12:00:00Z");

        assertThat(repository.acknowledgeQueuedCommand("machine-1", firstExecutionId, acknowledgedAt)).isOne();
        assertThat(repository.acknowledgeQueuedCommand("machine-1", firstExecutionId, acknowledgedAt)).isZero();
        assertThat(repository.acknowledgeQueuedCommand("machine-2", firstExecutionId, acknowledgedAt)).isZero();
        assertThat(repository.findByMachineIdAndExecutionId("machine-1", firstExecutionId))
                .hasValueSatisfying(row -> {
                    assertThat(row.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
                    assertThat(row.getStatusChangedAt()).isEqualTo(acknowledgedAt);
                    assertThat(row.getParentEventId()).isEqualTo(AUDIT_PARENT);
                    assertThat(row.getRootEventId()).isEqualTo(AUDIT_ROOT);
                });
        assertThat(repository.findByMachineIdAndExecutionId("machine-2", firstExecutionId))
                .hasValueSatisfying(row -> assertThat(row.getStatus()).isEqualTo(ExecutionStatus.CANCELLED));
    }

    @Test
    void expireWithoutAgentResult_onlyChangesAnOpenRowAndPreservesAuditLineage() {
        CommandExecution queued = repository.save(queuedRowWithAudit());
        Instant expiredAt = Instant.parse("2026-12-23T12:00:00Z");
        String error = "No result received";

        assertThat(repository.expireWithoutAgentResult(queued.getId(), expiredAt, error)).isOne();
        assertThat(repository.expireWithoutAgentResult(queued.getId(), expiredAt.plusSeconds(1), error)).isZero();
        assertThat(repository.acknowledgeQueuedCommand("machine-1", firstExecutionId, expiredAt)).isZero();
        assertThat(repository.findById(queued.getId())).hasValueSatisfying(row -> {
            assertThat(row.getStatus()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(row.getFailureReason()).isEqualTo(ExecutionFailureReason.NO_AGENT_RESULT);
            assertThat(row.getStatusChangedAt()).isEqualTo(expiredAt);
            assertThat(row.getFinishedAt()).isEqualTo(expiredAt);
            assertThat(row.getTimedOut()).isTrue();
            assertThat(row.getError()).isEqualTo(error);
            assertThat(row.getParentEventId()).isEqualTo(AUDIT_PARENT);
            assertThat(row.getRootEventId()).isEqualTo(AUDIT_ROOT);
        });
    }

    @Test
    @DisplayName("Given rows for several machines under one execution, when findByMachineIdAndExecutionId targets one pair, then exactly that row is returned")
    void findByMachineIdAndExecutionId_returnsTheUniqueRow() {
        repository.save(newRow("machine-1", firstExecutionId));
        repository.save(newRow("machine-2", firstExecutionId));

        Optional<CommandExecution> hit = repository.findByMachineIdAndExecutionId("machine-1", firstExecutionId);
        assertThat(hit).isPresent();
        assertThat(hit.get().getMachineId()).isEqualTo("machine-1");
        assertThat(hit.get().getExecutionId()).isEqualTo(firstExecutionId);

        // Same machine, different execution → no row.
        assertThat(repository.findByMachineIdAndExecutionId("machine-1", secondExecutionId)).isEmpty();
    }

    @Test
    @DisplayName("Given a batch fanned out to three machines (plus an unrelated execution), when findByExecutionId runs, then only that batch's three rows come back")
    void findByExecutionId_returnsAllRowsOfBatch() {
        repository.save(newRow("machine-1", firstExecutionId));
        repository.save(newRow("machine-2", firstExecutionId));
        repository.save(newRow("machine-3", firstExecutionId));
        repository.save(newRow("machine-1", secondExecutionId)); // different batch, must not leak

        List<CommandExecution> batch = repository.findByExecutionId(firstExecutionId);

        assertThat(batch).hasSize(3)
                .extracting(CommandExecution::getMachineId)
                .containsExactlyInAnyOrder("machine-1", "machine-2", "machine-3");
        assertThat(batch).allSatisfy(r -> assertThat(r.getExecutionId()).isEqualTo(firstExecutionId));
    }

    @Test
    @DisplayName("Given a row for (machine-1, exec-1), when another row with the same pair is saved, then Mongo rejects it (compound unique index)")
    void uniqueIndex_rejectsDuplicateMachineAndExecution() {
        repository.save(newRow("machine-1", firstExecutionId));

        assertThatThrownBy(() -> repository.save(newRow("machine-1", firstExecutionId)))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    @DisplayName("Given (machine-1, exec-1), when saving (machine-1, exec-2) and (machine-2, exec-1), then both coexist — uniqueness is on the PAIR, not either field alone")
    void uniqueIndex_allowsDifferentPairs() {
        repository.save(newRow("machine-1", firstExecutionId));

        CommandExecution sameMachineOtherExec = repository.save(newRow("machine-1", secondExecutionId));
        CommandExecution otherMachineSameExec = repository.save(newRow("machine-2", firstExecutionId));

        assertThat(sameMachineOtherExec.getId()).isNotBlank();
        assertThat(otherMachineSameExec.getId()).isNotBlank();
        assertThat(repository.findByExecutionId(firstExecutionId)).hasSize(2);
    }

    private CommandExecution queuedRowWithAudit() {
        return rowBuilder("machine-1", firstExecutionId)
                .status(ExecutionStatus.QUEUED)
                .parentEventId(AUDIT_PARENT)
                .rootEventId(AUDIT_ROOT)
                .build();
    }

    private static CommandExecution newRow(String machineId, String executionId) {
        return rowBuilder(machineId, executionId).build();
    }

    private static CommandExecution.CommandExecutionBuilder rowBuilder(String machineId, String executionId) {
        return CommandExecution.builder()
                .tenantId(TENANT_A)
                .executionId(executionId)
                .machineId(machineId)
                .command("uptime")
                .shell(ScriptShell.BASH)
                .privilegeLevel(PrivilegeLevel.ADMIN)
                .status(ExecutionStatus.RUNNING)
                .dispatchedAt(java.time.Instant.now())
                .statusChangedAt(Instant.now());
    }
}
