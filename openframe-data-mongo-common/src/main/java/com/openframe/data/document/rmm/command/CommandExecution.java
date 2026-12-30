package com.openframe.data.document.rmm.command;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.script.ScriptShell;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * Persisted record of a single ad-hoc command execution attempt — one machine's
 * slice of a batch command dispatch, one row in the Command Execution History.
 *
 * <p>Each target machine starts with a {@code QUEUED} row. A device acknowledgment
 * marks it {@code RUNNING}, and the result settles it with a terminal {@link ExecutionStatus}
 * and the available output.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@CustomerScoped
@Document(collection = "command_executions")
@CompoundIndex(
        name = "tenant_executionId_machineId_unique",
        def = "{'tenantId': 1, 'executionId': 1, 'machineId': 1}",
        unique = true
)
@CompoundIndex(
        name = "tenant_dispatchedAt",
        def = "{'tenantId': 1, 'dispatchedAt': -1}"
)
// Serves the watchdog sweep for QUEUED and RUNNING rows past their dispatch deadline.
@CompoundIndex(
        name = "status_dispatchedAt",
        def = "{'status': 1, 'dispatchedAt': 1}"
)
public class CommandExecution implements TenantScoped {

    /**
     * Maximum number of bytes of stdout / stderr persisted on the document.
     * Output larger than this is truncated and the corresponding
     * {@code *Truncated} flag is set; full output stays on the agent side.
     * Matches {@link ScriptExecution#MAX_OUTPUT_BYTES}.
     */
    public static final int MAX_OUTPUT_BYTES = 64 * 1024;

    @Id
    private String id;

    private String tenantId;

    @Indexed
    private String executionId;

    @Indexed
    private String machineId;

    /**
     * The customer the device belonged to when this row was written. Kept when the device later moves, so the history
     * stays with the customer it ran for (RBAC decision 4). Null on rows written before the stamp until the backfill.
     */
    private String organizationId;

    /** The raw shell command dispatched to the agent. */
    private String command;

    private ScriptShell shell;

    private PrivilegeLevel privilegeLevel;

    private Integer timeoutSeconds;

    private String initiatedBy;

    private String parentEventId;
    private String rootEventId;

    private ExecutionStatus status;
    private ExecutionFailureReason failureReason;

    private Instant dispatchedAt;
    private Instant statusChangedAt;
    private Instant finishedAt;
    private Integer exitCode;
    private Long executionTimeMs;
    private Boolean timedOut;
    private String stdout;
    private Boolean stdoutTruncated;
    private String stderr;
    private Boolean stderrTruncated;
    private String error;

    private boolean testRun;
}
