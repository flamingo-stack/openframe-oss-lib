package com.openframe.data.document.rmm.filter;

import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * Data-layer filter criteria for {@code ScriptExecution} queries. Mirrors the
 * API-layer {@code ScriptExecutionFilterInput} but lives here so the repository
 * stays dependency-free of the API module. The service maps between the two.
 *
 * <p>Mirrors the {@code ScriptQueryFilter} pattern.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScriptExecutionQueryFilter {

    /** Match executions whose {@code status} is ANY of these. {@code null}/empty = no status constraint. */
    private List<ExecutionStatus> statuses;

    /** Match executions whose {@code initiatedBy} (initiator user id) is ANY of these. {@code null}/empty = no constraint. */
    private List<String> initiatedByIds;

    /** Match executions whose {@code machineId} is ANY of these. {@code null}/empty = no constraint. */
    private List<String> machineIds;

    private List<String> executionIds;

    /** Inclusive lower bound on {@code dispatchedAt}. {@code null} = no lower bound. Mirrors the Logs {@code timestampFrom} pattern. */
    private Instant dispatchedAtFrom;

    /** Inclusive upper bound on {@code dispatchedAt}. {@code null} = no upper bound. Mirrors the Logs {@code timestampTo} pattern. */
    private Instant dispatchedAtTo;

    /**
     * Hide executions whose {@code source} is ANY of these. {@code null}/empty = no
     * exclusion. Set by the service layer — which sources a view hides is a business
     * rule, not a repository default.
     */
    private List<ExecutionSource> excludedSources;

    /** Hide test runs. Set by the service layer, like {@link #excludedSources}. */
    private boolean excludeTestRuns;
}
