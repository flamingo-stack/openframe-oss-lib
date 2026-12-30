package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.AvailableDeviceEdge;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilterInput;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.dto.rmm.schedule.CreateScriptScheduleInput;
import com.openframe.api.dto.rmm.schedule.ScheduleDeviceCriteriaInput;
import com.openframe.api.dto.rmm.schedule.ScheduledScriptCustomParamsInput;
import com.openframe.api.dto.rmm.schedule.ScriptScheduleFilterInput;
import com.openframe.api.dto.rmm.schedule.ScriptScheduleFilters;
import com.openframe.api.dto.rmm.schedule.ScriptScheduleResponse;
import com.openframe.api.dto.rmm.schedule.UpdateScriptScheduleInput;
import com.openframe.api.dto.rmm.script.ScriptFilterOption;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.mapper.GraphQLScriptScheduleMapper;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.script.ScriptDispatchService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptDeviceService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptFilterService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptService;
import com.openframe.api.service.rmm.script.ScriptService;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceCriteria;
import com.openframe.data.document.rmm.schedule.ScheduledScriptCustomParams;
import com.openframe.data.document.rmm.script.ScriptEnvVar;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dataloader.DataLoader;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_ARCHIVE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_CRITERIA_SET;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_UNARCHIVE;
import static com.openframe.data.document.audit.AuditDetailKey.DEVICE_TYPES;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.OS_TYPES;
import static com.openframe.graphql.relay.NodeType.MACHINE;
import static com.openframe.graphql.relay.NodeType.SCRIPT;
import static com.openframe.graphql.relay.NodeType.SCRIPT_SCHEDULE;
import static com.openframe.graphql.relay.NodeType.USER;

/**
 * GraphQL resolver for RMM script-schedule CRUD. Pure passthrough to
 * {@link ScheduleScriptService} — tenant scoping is resolved inside the service
 * via {@code TenantIdProvider}. Mirrors {@code ScriptDataFetcher} (minus
 * run/dispatch/tags).
 */
@DgsComponent
@RequiredArgsConstructor
@Slf4j
@Validated
public class ScriptScheduleDataFetcher {

    private final ScheduleScriptService scheduleService;
    private final ScheduleScriptFilterService scheduleFilterService;
    private final ScriptService scriptService;
    private final ScheduleScriptDeviceService scheduleDeviceService;
    private final ScriptDispatchService scriptDispatchService;
    private final GraphQLScriptScheduleMapper scheduleMapper;
    private final DeviceService deviceService;
    private final GraphQLDeviceMapper deviceMapper;
    private final RelayIdCodec relayIdCodec;

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_RUNS_VIEW)
    public ScriptScheduleResponse scriptSchedule(@InputArgument @NotBlank String id) {
        String scheduleId = relayIdCodec.decode(id, SCRIPT_SCHEDULE);
        return scheduleService.get(scheduleId);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_RUNS_VIEW)
    public CountedGenericConnection<GenericEdge<ScriptScheduleResponse>> scriptSchedules(
            @InputArgument @Valid ScriptScheduleFilterInput filter,
            @InputArgument String search,
            @InputArgument @Valid SortInput sort,
            @InputArgument Integer first,
            @InputArgument String after,
            @InputArgument Integer last,
            @InputArgument String before) {

        decodeAuthorIds(filter);
        ConnectionArgs args = ConnectionArgs.builder()
                .first(first).after(after).last(last).before(before)
                .build();
        CursorPaginationCriteria pagination = scheduleMapper.toCursorPaginationCriteria(args);
        CountedGenericQueryResult<ScriptScheduleResponse> result =
                scheduleService.list(filter, search, sort, pagination);
        return scheduleMapper.toConnection(result);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_RUNS_VIEW)
    public ScriptScheduleFilters scriptScheduleFilters(@InputArgument @Valid ScriptScheduleFilterInput filter) {
        decodeAuthorIds(filter);
        ScriptScheduleFilters filters = scheduleFilterService.getScriptScheduleFilters(filter);
        // authors facet values are raw user ids — re-encode to User global ids so the dashboard
        // sends the same global id back in authorIds (which is decoded above).
        List<ScriptFilterOption> authors = filters.getAuthors();
        encodeNodeOptions(authors, USER);
        return filters;
    }

    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse createScriptSchedule(@InputArgument @Valid CreateScriptScheduleInput input,
                                                       @AuthenticationPrincipal AuthPrincipal principal) {
        List<String> scriptGlobalIds = input.getScriptIds();
        List<String> scriptIds = relayIdCodec.decodeAll(scriptGlobalIds, SCRIPT);
        input.setScriptIds(scriptIds);
        List<ScheduledScriptCustomParamsInput> customParams = input.getScriptCustomParams();
        decodeCustomParamsScriptIds(customParams);
        String userId = principal.getId();
        return scheduleService.create(input, userId);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse updateScriptSchedule(@InputArgument @Valid UpdateScriptScheduleInput input) {
        String scheduleGlobalId = input.getId();
        List<String> scriptGlobalIds = input.getScriptIds();
        String scheduleId = relayIdCodec.decode(scheduleGlobalId, SCRIPT_SCHEDULE);
        List<String> scriptIds = relayIdCodec.decodeAll(scriptGlobalIds, SCRIPT);
        input.setId(scheduleId);
        input.setScriptIds(scriptIds);
        List<ScheduledScriptCustomParamsInput> customParams = input.getScriptCustomParams();
        decodeCustomParamsScriptIds(customParams);
        return scheduleService.update(input);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public String deleteScriptSchedule(@InputArgument @NotBlank String id) {
        String scheduleId = relayIdCodec.decode(id, SCRIPT_SCHEDULE);
        return scheduleService.delete(scheduleId);
    }

    @DgsMutation
    @Audited(action = SCRIPT_SCHEDULE_ARCHIVE, targetId = "rawId(#id)")
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse archiveScriptSchedule(@InputArgument @NotBlank String id) {
        String scheduleId = relayIdCodec.decode(id, SCRIPT_SCHEDULE);
        return scheduleService.archive(scheduleId);
    }

    @DgsMutation
    @Audited(action = SCRIPT_SCHEDULE_UNARCHIVE, targetId = "rawId(#id)")
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse unarchiveScriptSchedule(@InputArgument @NotBlank String id) {
        String scheduleId = relayIdCodec.decode(id, SCRIPT_SCHEDULE);
        return scheduleService.unarchive(scheduleId);
    }

    /**
     * Replace the devices assigned to a schedule.
     */
    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse setScriptScheduleDevices(@InputArgument @NotBlank String scheduleId,
                                                           @InputArgument List<String> machineIds,
                                                           @AuthenticationPrincipal AuthPrincipal principal) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        List<String> rawMachineIds = relayIdCodec.decodeAll(machineIds, MACHINE);
        String userId = principal.getId();
        scheduleDeviceService.setDevices(rawScheduleId, rawMachineIds, userId);
        return scheduleService.get(rawScheduleId);
    }

    /** Incrementally assign the given devices (the "+"/"Add selected" actions). Idempotent. */
    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse addDevicesToSchedule(@InputArgument @NotBlank String scheduleId,
                                                       @InputArgument List<String> machineIds,
                                                       @AuthenticationPrincipal AuthPrincipal principal) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        List<String> rawMachineIds = relayIdCodec.decodeAll(machineIds, MACHINE);
        String userId = principal.getId();
        scheduleDeviceService.addDevices(rawScheduleId, rawMachineIds, userId);
        return scheduleService.get(rawScheduleId);
    }

    /** Incrementally unassign the given devices (the trash / "Remove selected" actions). */
    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse removeDevicesFromSchedule(@InputArgument @NotBlank String scheduleId,
                                                            @InputArgument List<String> machineIds,
                                                            @AuthenticationPrincipal AuthPrincipal principal) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        List<String> rawMachineIds = relayIdCodec.decodeAll(machineIds, MACHINE);
        String userId = principal.getId();
        scheduleDeviceService.removeDevices(rawScheduleId, rawMachineIds, userId);
        return scheduleService.get(rawScheduleId);
    }

    /** Assign ALL devices matching the current Available-Devices filter/search (the "Add N Devices" action). */
    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse addAllDevicesToSchedule(@InputArgument @NotBlank String scheduleId,
                                                          @InputArgument @Valid DeviceFilterInput filter,
                                                          @InputArgument String search,
                                                          @AuthenticationPrincipal AuthPrincipal principal) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        ScriptScheduleResponse schedule = scheduleService.get(rawScheduleId);
        DeviceFilterCriteria filterOptions = deviceMapper.toDeviceFilterCriteria(filter);
        List<String> ids = deviceService.findDeviceIdsForPlatforms(schedule.getSupportedPlatforms(), filterOptions, search);
        scheduleDeviceService.addDevices(rawScheduleId, ids, principal.getId());
        return scheduleService.get(rawScheduleId);
    }

    /**
     * Unassign ALL currently-assigned devices matching the Selected-Devices filter/search (the
     * "Remove N Devices" action). With no filter this clears the whole assignment.
     */
    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse removeAllDevicesFromSchedule(@InputArgument @NotBlank String scheduleId,
                                                               @InputArgument @Valid DeviceFilterInput filter,
                                                               @InputArgument String search,
                                                               @AuthenticationPrincipal AuthPrincipal principal) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        List<String> assigned = scheduleDeviceService.getMachineIds(rawScheduleId);
        DeviceFilterCriteria filterOptions = deviceMapper.toDeviceFilterCriteria(filter);
        List<String> ids = deviceService.findAssignedDeviceIds(assigned, filterOptions, search);
        scheduleDeviceService.removeDevices(rawScheduleId, ids, principal.getId());
        return scheduleService.get(rawScheduleId);
    }

    /**
     * Switch a schedule to CRITERIA device selection and store its rule (the "Select Devices by
     * Criteria" → Save Devices action). Targets are then resolved live, so devices registered later
     * that match the rule are picked up automatically.
     */
    @DgsMutation
    @Audited(action = SCRIPT_SCHEDULE_CRITERIA_SET, targetId = "rawId(#scheduleId)",
            details = {
                    @AuditDetail(key = ORGANIZATION_IDS, value = "#criteria?.organizationIds"),
                    @AuditDetail(key = DEVICE_TYPES, value = "#criteria?.deviceTypes"),
                    @AuditDetail(key = OS_TYPES, value = "#criteria?.osTypes")})
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public ScriptScheduleResponse setScheduleDeviceCriteria(@InputArgument @NotBlank String scheduleId,
                                                            @InputArgument @Valid ScheduleDeviceCriteriaInput criteria,
                                                            @AuthenticationPrincipal AuthPrincipal principal) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        ScheduleDeviceCriteria domainCriteria = ScheduleDeviceCriteria.builder()
                .organizationIds(criteria.getOrganizationIds())
                .deviceTypes(criteria.getDeviceTypes())
                .osTypes(criteria.getOsTypes())
                .build();
        scheduleDeviceService.applyCriteria(rawScheduleId, domainCriteria, principal.getId());
        return scheduleService.get(rawScheduleId);
    }

    /**
     * Ad-hoc "run now" of a schedule.
     */
    @DgsMutation
    @RequiresPermission(Permissions.SCRIPT_RUNS_MANAGE)
    public DispatchResponse runScheduleJobNow(@InputArgument @NotBlank String scheduleId) {
        String rawScheduleId = relayIdCodec.decode(scheduleId, SCRIPT_SCHEDULE);
        String userId = getCurrentUserId();
        return scriptDispatchService.runSchedule(rawScheduleId, userId).response();
    }

    /**
     * Resolves {@code ScriptSchedule.scripts} from the stored script ids.
     */
    @DgsData(parentType = "ScriptSchedule", field = "scripts")
    public List<ScriptResponse> scripts(DgsDataFetchingEnvironment dfe) {
        ScriptScheduleResponse schedule = dfe.getSource();
        List<String> ids = schedule.getScriptIds();
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Map<String, ScriptResponse> byId = scriptService.getScriptsByIds(ids).stream()
                .collect(Collectors.toMap(ScriptResponse::getId, Function.identity(), (a, b) -> a));
        return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    @DgsData(parentType = "ScriptSchedule", field = "scriptCustomParams")
    public List<ScheduledScriptCustomParams> scriptCustomParams(DgsDataFetchingEnvironment dfe) {
        ScriptScheduleResponse schedule = dfe.getSource();
        List<ScheduledScriptCustomParams> params = schedule.getScriptCustomParams();
        if (params == null || params.isEmpty()) {
            return List.of();
        }
        return params.stream()
                .map(this::toCustomParamsView)
                .toList();
    }

    private ScheduledScriptCustomParams toCustomParamsView(ScheduledScriptCustomParams params) {
        String rawScriptId = params.getScriptId();
        List<ScriptEnvVar> envVars = params.getEnvVars();
        String scriptId = relayIdCodec.encode(SCRIPT, rawScriptId);
        List<ScriptEnvVar> maskedEnvVars = maskEnvVars(envVars);
        return ScheduledScriptCustomParams.builder()
                .scriptId(scriptId)
                .args(params.getArgs())
                .envVars(maskedEnvVars)
                .build();
    }

    private static List<ScriptEnvVar> maskEnvVars(List<ScriptEnvVar> envVars) {
        if (envVars == null) {
            return null;
        }
        return envVars.stream()
                .map(ScriptScheduleDataFetcher::maskSingleEnvVar)
                .toList();
    }

    private static ScriptEnvVar maskSingleEnvVar(ScriptEnvVar v) {
        String name = v.getName();
        boolean secret = v.isSecret();
        String value = secret ? null : v.getValue();
        return ScriptEnvVar.builder()
                .name(name)
                .value(value)
                .secret(secret)
                .build();
    }

    /**
     * Resolves {@code ScriptSchedule.assignedDevices} as a Relay connection — same
     * filter/search/sort/pagination machinery as the top-level {@code devices} query, scoped to
     * the machineIds assigned to this schedule. Resolved synchronously (no chained DataLoaders,
     * which is what previously deadlocked and 504'd this field); {@code Machine.organization} and
     * the like still batch per request at the next level.
     */
    @DgsData(parentType = "ScriptSchedule", field = "assignedDevices")
    public CountedGenericConnection<GenericEdge<Machine>> assignedDevices(
            DgsDataFetchingEnvironment dfe,
            @InputArgument @Valid DeviceFilterInput filter,
            @InputArgument Integer first,
            @InputArgument String after,
            @InputArgument Integer last,
            @InputArgument String before,
            @InputArgument String search,
            @InputArgument @Valid SortInput sort) {
        ScriptScheduleResponse schedule = dfe.getSource();
        List<String> machineIds = scheduleDeviceService.getMachineIds(schedule.getId());

        DeviceFilterCriteria filterOptions = deviceMapper.toDeviceFilterCriteria(filter);
        ConnectionArgs connectionArgs = ConnectionArgs.builder().first(first).after(after).last(last).before(before).build();
        CursorPaginationCriteria pagination = deviceMapper.toCursorPaginationCriteria(connectionArgs);
        CountedGenericQueryResult<Machine> result =
                deviceService.queryAssignedDevices(machineIds, filterOptions, pagination, search, sort);
        return deviceMapper.toDeviceConnection(result);
    }

    @DgsData(parentType = "ScriptSchedule", field = "availableDevices")
    public CountedGenericConnection<AvailableDeviceEdge> availableDevices(
            DgsDataFetchingEnvironment dfe,
            @InputArgument @Valid DeviceFilterInput filter,
            @InputArgument Integer first,
            @InputArgument String after,
            @InputArgument Integer last,
            @InputArgument String before,
            @InputArgument String search,
            @InputArgument @Valid SortInput sort) {
        ScriptScheduleResponse schedule = dfe.getSource();
        DeviceFilterCriteria filterOptions = deviceMapper.toDeviceFilterCriteria(filter);
        ConnectionArgs connectionArgs = ConnectionArgs.builder().first(first).after(after).last(last).before(before).build();
        CursorPaginationCriteria pagination = deviceMapper.toCursorPaginationCriteria(connectionArgs);
        Set<String> assignedMachineIds = new HashSet<>(scheduleDeviceService.getMachineIds(schedule.getId()));
        CountedGenericQueryResult<Machine> result = deviceService.queryAvailableDevicesForSchedule(
                schedule.getSupportedPlatforms(), assignedMachineIds, filterOptions, pagination, search);
        return deviceMapper.toAvailableDeviceConnection(result, assignedMachineIds);
    }

    @DgsData(parentType = "ScriptSchedule", field = "assignedDeviceFilters")
    public DeviceFilters assignedDeviceFilters(
            DgsDataFetchingEnvironment dfe,
            @InputArgument @Valid DeviceFilterInput filter,
            @InputArgument String search) {
        ScriptScheduleResponse schedule = dfe.getSource();
        List<String> machineIds = scheduleDeviceService.getMachineIds(schedule.getId());
        DeviceFilterCriteria filterOptions = deviceMapper.toDeviceFilterCriteria(filter);
        return deviceService.getAssignedDeviceFilters(machineIds, filterOptions, search);
    }

    @DgsData(parentType = "ScriptSchedule", field = "availableDeviceFilters")
    public DeviceFilters availableDeviceFilters(
            DgsDataFetchingEnvironment dfe,
            @InputArgument @Valid DeviceFilterInput filter,
            @InputArgument String search) {
        ScriptScheduleResponse schedule = dfe.getSource();
        DeviceFilterCriteria filterOptions = deviceMapper.toDeviceFilterCriteria(filter);
        return deviceService.getAvailableDeviceFilters(schedule.getSupportedPlatforms(), filterOptions, search);
    }

    /** Resolves {@code ScriptSchedule.deviceCount} (the DEVICES column), batched per request. */
    @DgsData(parentType = "ScriptSchedule", field = "deviceCount")
    public CompletableFuture<Integer> deviceCount(DgsDataFetchingEnvironment dfe) {
        ScriptScheduleResponse schedule = Objects.requireNonNull(dfe.getSource(), "deviceCount: null source schedule");
        DataLoader<String, Integer> countLoader = Objects.requireNonNull(
                dfe.getDataLoader("scriptScheduleDeviceCountDataLoader"),
                "scriptScheduleDeviceCountDataLoader is not registered");
        return countLoader.load(schedule.getId());
    }

    /** Resolves {@code ScriptSchedule.author} from {@code createdBy}, batched via the user loader. */
    @DgsData(parentType = "ScriptSchedule", field = "author")
    public CompletableFuture<UserResponse> author(DgsDataFetchingEnvironment dfe) {
        ScriptScheduleResponse schedule = dfe.getSource();
        if (schedule.getCreatedBy() == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, UserResponse> loader = dfe.getDataLoader("userDataLoader");
        return loader.load(schedule.getCreatedBy());
    }

    private void decodeAuthorIds(ScriptScheduleFilterInput filter) {
        if (filter == null) {
            return;
        }
        List<String> authorGlobalIds = filter.getAuthorIds();
        List<String> authorIds = relayIdCodec.decodeAll(authorGlobalIds, USER);
        filter.setAuthorIds(authorIds);
    }

    /** Decode each custom-params {@code scriptId} (Script global id → raw) in place before the service. */
    private void decodeCustomParamsScriptIds(List<ScheduledScriptCustomParamsInput> customParams) {
        if (customParams == null) {
            return;
        }
        customParams.forEach(this::decodeCustomParamsScriptId);
    }

    private void decodeCustomParamsScriptId(ScheduledScriptCustomParamsInput params) {
        String scriptGlobalId = params.getScriptId();
        String scriptId = relayIdCodec.decode(scriptGlobalId, SCRIPT);
        params.setScriptId(scriptId);
    }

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

    private String getCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return AuthPrincipal.fromJwt((Jwt) auth.getPrincipal()).getId();
    }
}
