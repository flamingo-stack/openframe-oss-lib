package com.openframe.data.repository.rmm;

import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Repository for {@link CommandExecution} batch-command history rows. Mirrors
 * {@code ScriptExecutionRepository}.
 */
@Repository
public interface CommandExecutionRepository extends MongoRepository<CommandExecution, String> {

    /** Tenant-scoped lookup by Mongo {@code _id} — backs Relay {@code node(id)} refetch. */
    Optional<CommandExecution> findByTenantIdAndId(String tenantId, String id);

    /** The per-machine row of a batch — used by the result write-back handler and getBatchResults. */
    Optional<CommandExecution> findByTenantIdAndExecutionIdAndMachineId(String tenantId, String executionId, String machineId);

    /** First row of an execution (any machine) — convenience for execution-level metadata. */
    Optional<CommandExecution> findFirstByTenantIdAndExecutionId(String tenantId, String executionId);

    /** Watchdog coarse pre-filter for executions awaiting a result. */
    List<CommandExecution> findByStatusInAndDispatchedAtBefore(List<ExecutionStatus> statuses, Instant dispatchedAtBefore);

    List<CommandExecution> findByStatusAndDispatchedAtBefore(ExecutionStatus status, Instant dispatchedAtBefore);

    @Query("{ '_id': ?0, 'status': { '$in': ['QUEUED', 'RUNNING'] } }")
    @Update("""
            { '$set': { 'status': 'FAILED', 'failureReason': 'NO_AGENT_RESULT', 'statusChangedAt': ?1,
                       'finishedAt': ?1, 'timedOut': true, 'error': ?2 } }
            """)
    long expireWithoutAgentResult(String id, Instant expiredAt, String error);

    /**
     * Routing lookup used by {@code CommandResultDeserializer} BEFORE tenant
     * enrichment — hence no tenantId. {@code (machineId, executionId)} is
     * effectively unique within the {@code (tenantId, executionId, machineId)}
     * compound index.
     */
    Optional<CommandExecution> findByMachineIdAndExecutionId(String machineId, String executionId);

    @Query("{ 'machineId': ?0, 'executionId': ?1, 'status': 'QUEUED' }")
    @Update("{ '$set': { 'status': 'RUNNING', 'statusChangedAt': ?2 } }")
    long acknowledgeQueuedCommand(String machineId, String executionId, Instant acknowledgedAt);

    /** All per-machine rows of one batch execution. */
    java.util.List<CommandExecution> findByExecutionId(String executionId);
}
