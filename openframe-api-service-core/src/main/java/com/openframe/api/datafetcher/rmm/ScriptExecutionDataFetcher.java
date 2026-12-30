package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.rmm.execution.ScriptExecutionFilterInput;
import com.openframe.api.dto.rmm.execution.ScriptExecutionFilters;
import com.openframe.api.dto.rmm.execution.ScriptExecutionResponse;
import com.openframe.api.dto.rmm.script.ScriptFilterOption;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.mapper.GraphQLScriptExecutionMapper;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.api.service.rmm.script.ScriptExecutionFilterService;
import com.openframe.api.service.rmm.script.ScriptExecutionService;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.filter.ExecutionOwnerScope;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dataloader.DataLoader;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.openframe.data.document.audit.AuditAction.SCRIPT_OUTPUT_VIEW;
import static com.openframe.data.document.audit.AuditDetailKey.EXECUTION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditTargetType.EXECUTION;
import static com.openframe.graphql.relay.NodeType.SCRIPT;
import static com.openframe.graphql.relay.NodeType.SCRIPT_EXECUTION;
import static com.openframe.graphql.relay.NodeType.SCRIPT_SCHEDULE;
import static com.openframe.graphql.relay.NodeType.USER;

/**
 * GraphQL resolver for the Execution History tab — the same handler backs both the
 * per-script variant ({@code scriptExecutions}) and the per-schedule variant
 * ({@code scheduleExecutions}), since {@link ExecutionOwnerScope} lets a single
 * service call cover both. Field resolvers on {@code ScriptExecution} live here too
 * so they aren't duplicated between the two views.
 *
 * <p>Tenant scoping is delegated to {@link ScriptExecutionService} via
 * {@code TenantIdProvider}.
 *
 * <p>{@code Execution.initiator} is resolved via the shared {@code userDataLoader},
 * batching User lookups across all rows in the page — same pattern as
 * {@code Script.author}. {@code Execution.scriptName} is resolved the same way via
 * {@code scriptDataLoader}, rather than being snapshotted onto the document.
 */
@DgsComponent
@RequiredArgsConstructor
@Slf4j
public class ScriptExecutionDataFetcher {

    private final ScriptExecutionService scriptExecutionService;
    private final ScriptExecutionFilterService scriptExecutionFilterService;
    private final GraphQLScriptExecutionMapper executionMapper;
    private final RelayIdCodec relayIdCodec;

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_RUNS_VIEW)
    public ScriptExecutionResponse scriptExecution(@InputArgument @NotBlank String id) {
        String executionId = relayIdCodec.decode(id, SCRIPT_EXECUTION);
        return scriptExecutionService.get(executionId);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_RUNS_VIEW)
    public CountedGenericConnection<GenericEdge<ScriptExecutionResponse>> scriptExecutions(
            @InputArgument @NotBlank String scriptId,
            @InputArgument @Valid ScriptExecutionFilterInput filter,
            @InputArgument String search,
            @InputArgument @Valid SortInput sort,
            @InputArgument Integer first,
            @InputArgument String after,
            @InputArgument Integer last,
            @InputArgument String before) {
        String rawScriptId = relayIdCodec.decode(scriptId, SCRIPT);
        ExecutionOwnerScope owner = ExecutionOwnerScope.forScript(rawScriptId);
        return listExecutions(owner, filter, search, sort, first, after, last, before);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_RUNS_VIEW)
    public CountedGenericConnection<GenericEdge<ScriptExecutionResponse>> scheduleExecutions(
            @InputArgument @NotBlank String scheduleId,
            @InputArgument @Valid ScriptExecutionFilterInput filter,
            @InputArgument String search,
            @InputArgument @Valid SortInput sort,
            @InputArgument Integer first,
            @InputArgument String after,
            @InputArgument Integer last,
            @InputArgument String before) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        ExecutionOwnerScope owner = ExecutionOwnerScope.forSchedule(rawScheduleId);
        return listExecutions(owner, filter, search, sort, first, after, last, before);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public CountedGenericConnection<GenericEdge<ScriptExecutionResponse>> softwareExecutions(
            @InputArgument PackageManagerType packageManager,
            @InputArgument @NotBlank String packageName,
            @InputArgument SoftwareAction action,
            @InputArgument @Valid ScriptExecutionFilterInput filter,
            @InputArgument String search,
            @InputArgument @Valid SortInput sort,
            @InputArgument Integer first,
            @InputArgument String after,
            @InputArgument Integer last,
            @InputArgument String before) {
        return listExecutions(ExecutionOwnerScope.forSoftware(packageManager, packageName, action),
                filter, search, sort, first, after, last, before);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_RUNS_VIEW)
    public ScriptExecutionFilters scriptExecutionFilters(
            @InputArgument @NotBlank String scriptId,
            @InputArgument ScriptExecutionFilterInput filter,
            @InputArgument String search) {
        String rawScriptId = relayIdCodec.decode(scriptId, SCRIPT);
        ExecutionOwnerScope owner = ExecutionOwnerScope.forScript(rawScriptId);
        return facetExecutions(owner, filter, search);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public ScriptExecutionFilters softwareExecutionFilters(
            @InputArgument PackageManagerType packageManager,
            @InputArgument @NotBlank String packageName,
            @InputArgument SoftwareAction action,
            @InputArgument ScriptExecutionFilterInput filter,
            @InputArgument String search) {
        return facetExecutions(ExecutionOwnerScope.forSoftware(packageManager, packageName, action), filter, search);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_RUNS_VIEW)
    public ScriptExecutionFilters scheduleExecutionFilters(
            @InputArgument @NotBlank String scheduleId,
            @InputArgument ScriptExecutionFilterInput filter,
            @InputArgument String search) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        ExecutionOwnerScope owner = ExecutionOwnerScope.forSchedule(rawScheduleId);
        return facetExecutions(owner, filter, search);
    }

    /** Decode Relay-encoded initiator ids, build connection args, delegate to the service. */
    private CountedGenericConnection<GenericEdge<ScriptExecutionResponse>> listExecutions(
            ExecutionOwnerScope owner,
            ScriptExecutionFilterInput filter, String search, SortInput sort,
            Integer first, String after, Integer last, String before) {
        decodeInitiatorIds(filter);
        ConnectionArgs args = ConnectionArgs.builder()
                .first(first).after(after).last(last).before(before)
                .build();
        CursorPaginationCriteria pagination = executionMapper.toCursorPaginationCriteria(args);
        CountedGenericQueryResult<ScriptExecutionResponse> result =
                scriptExecutionService.list(owner, filter, search, sort, pagination);
        return executionMapper.toConnection(result);
    }

    /** Decode + re-encode initiator ids, delegate to the facet service. */
    private ScriptExecutionFilters facetExecutions(ExecutionOwnerScope owner,
                                                   ScriptExecutionFilterInput filter, String search) {
        decodeInitiatorIds(filter);
        ScriptExecutionFilters filters = scriptExecutionFilterService.getExecutionFilters(owner, filter, search);
        // initiators facet values are raw user ids — re-encode to User global ids so the
        // dashboard sends the same global id back in initiatorIds (which is decoded above).
        List<ScriptFilterOption> initiators = filters.getInitiators();
        encodeNodeOptions(initiators, USER);
        return filters;
    }

    private void decodeInitiatorIds(ScriptExecutionFilterInput filter) {
        if (filter == null) {
            return;
        }
        List<String> initiatorGlobalIds = filter.getInitiatorIds();
        List<String> initiatorIds = relayIdCodec.decodeAll(initiatorGlobalIds, USER);
        filter.setInitiatorIds(initiatorIds);
    }

    /** Re-encode a facet's raw option values to Relay global ids of the given node type (in place). */
    private void encodeNodeOptions(List<ScriptFilterOption> options, NodeType nodeType) {
        if (options == null) {
            return;
        }
        options.forEach(option -> encodeNodeOption(option, nodeType));
    }

    private void encodeNodeOption(ScriptFilterOption option, NodeType nodeType) {
        String rawId = option.getValue();
        String globalId = relayIdCodec.encode(nodeType, rawId);
        option.setValue(globalId);
    }

    @DgsData(parentType = "ScriptExecution", field = "initiator")
    public CompletableFuture<UserResponse> initiator(DgsDataFetchingEnvironment dfe) {
        ScriptExecutionResponse execution = dfe.getSource();
        if (execution.getInitiatedBy() == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, UserResponse> loader = dfe.getDataLoader("userDataLoader");
        return loader.load(execution.getInitiatedBy());
    }

    @DgsData(parentType = "ScriptExecution", field = "scriptName")
    public CompletableFuture<String> scriptName(DgsDataFetchingEnvironment dfe) {
        ScriptExecutionResponse execution = dfe.getSource();
        if (execution.getScriptId() == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, ScriptResponse> loader = dfe.getDataLoader("scriptDataLoader");
        return loader.load(execution.getScriptId())
                .thenApply(script -> script == null ? null : script.getName());
    }

    @DgsData(parentType = "ScriptExecution", field = "machine")
    public CompletableFuture<Machine> machine(DgsDataFetchingEnvironment dfe) {
        ScriptExecutionResponse execution = dfe.getSource();
        if (execution.getMachineId() == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, Machine> loader = dfe.getDataLoader("machineDataLoader");
        return loader.load(execution.getMachineId());
    }

    @DgsData(parentType = "ScriptExecution", field = "stdout")
    @DgsData(parentType = "ScriptExecution", field = "stderr")
    @Audited(action = SCRIPT_OUTPUT_VIEW, targetType = EXECUTION, targetId = "#dfe.source.id",
            storeIf = "#result?.isBlank() == false",
            details = {
                    @AuditDetail(key = EXECUTION_IDS, value = "{#dfe.source.executionId}"),
                    @AuditDetail(key = MACHINE_IDS, value = "{#dfe.source.machineId}")})
    public String output(DgsDataFetchingEnvironment dfe) {
        ScriptExecutionResponse execution = dfe.getSource();
        return "stdout".equals(dfe.getField().getName()) ? execution.getStdout() : execution.getStderr();
    }
}
