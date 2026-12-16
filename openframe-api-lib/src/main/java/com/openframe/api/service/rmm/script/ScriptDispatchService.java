package com.openframe.api.service.rmm.script;

import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.dto.rmm.schedule.ScriptScheduleResponse;
import com.openframe.api.dto.rmm.script.BatchRunScriptInput;
import com.openframe.api.dto.rmm.script.RunScriptInput;
import com.openframe.api.dto.rmm.script.ScriptEnvVarInput;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.mapper.ScriptEnvVarMapper;
import com.openframe.api.mapper.ScriptSecretSealer;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptDeviceService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptService;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.schedule.ScheduleScriptExecution;
import com.openframe.data.document.rmm.schedule.ScheduledScriptCustomParams;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.ScriptEnvVar;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.nats.delivery.ScheduleOfflineRule;
import com.openframe.data.nats.delivery.ScriptScheduleDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.rmm.model.ScriptMessage;
import com.openframe.data.nats.rmm.model.ScriptScheduleExecutionItem;
import com.openframe.data.nats.rmm.model.ScriptScheduleExecutionMessage;
import com.openframe.data.nats.rmm.publisher.ScriptNatsPublisher;
import com.openframe.data.nats.rmm.util.ScriptArgsTokenizer;
import com.openframe.data.repository.device.MachineOrganizationLookup;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScheduleScriptExecutionRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.SCRIPT_RUN;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_RUN;

/**
 * Dispatches a <b>saved</b> script from the dashboard to the target agent over <b>core NATS</b>.
 *
 * <p>{@code executionId} is generated server-side and returned to the dashboard so it
 * can correlate the asynchronous agent result. The id is intentionally NOT placed
 * inside the agent-bound {@link ScriptMessage} wire payload — the agent does not
 * need it to execute the script and the result-side correlation lives on a separate
 * channel.
 */
@Slf4j
@Service
@ConditionalOnProperty("spring.cloud.stream.enabled")
@RequiredArgsConstructor
public class ScriptDispatchService {

    private final ScriptService scriptService;
    private final ScriptNatsPublisher scriptNatsPublisher;
    private final DeliveryRouter deliveryRouter;
    private final DeviceService deviceService;
    private final ScriptExecutionService scriptExecutionService;
    private final ScheduleScriptService scheduleScriptService;
    private final ScheduleScriptDeviceService scheduleScriptDeviceService;
    private final ScheduleScriptExecutionRepository scheduleScriptExecutionRepository;
    private final TenantIdProvider tenantIdProvider;
    private final ScriptTimeoutValidator timeoutValidator;
    private final ObjectProvider<ScriptSecretSealer> secretSealer;
    private final AuditedMethodRunner auditedMethodRunner;
    private final MachineRepository machineRepository;

    public DispatchResponse runScript(RunScriptInput input, String initiatedBy, ExecutionSource source) {
        AuditCall auditCall = auditCallOfRun(input.getScriptId(), List.of(input.getMachineId()),
                input.getPrivilegeLevel(), source, input.getEnvVars(), Map.of());
        return auditedMethodRunner.run(auditCall, () -> dispatchToDevice(input, initiatedBy, source)).response();
    }

    private Dispatched dispatchToDevice(RunScriptInput input, String initiatedBy, ExecutionSource source) {
        timeoutValidator.validate(input.getTimeoutSeconds());
        ScriptEnvVarMapper.validate(input.getEnvVars());
        deviceService.verifyDispatchable(input.getMachineId());

        // Tenant-scoped lookup; throws if the script is missing or soft-deleted.
        ScriptResponse script = scriptService.get(input.getScriptId());
        String executionId = UUID.randomUUID().toString();
        Integer timeoutSeconds = effectiveTimeout(input.getTimeoutSeconds(), script.getDefaultTimeoutSeconds());

        // Persist the effective timeout on the row so the watchdog can derive a
        // per-execution stuck-threshold from it.
        scriptExecutionService.create(executionId, script.getId(),
                input.getMachineId(), input.getPrivilegeLevel(), timeoutSeconds, initiatedBy, source);

        ScriptMessage message = ScriptMessage.builder()
                .executionId(executionId)
                .scriptId(script.getId())
                .machineId(input.getMachineId())
                .code(script.getScriptBody())
                .shell(script.getShell())
                .privilegeLevel(input.getPrivilegeLevel())
                .args(ScriptArgsTokenizer.tokenize(input.getArgs() != null ? input.getArgs() : script.getDefaultArgs()))
                .timeoutSeconds(timeoutSeconds)
                .envVars(mergeEnvVars(script.getEnvVars(), input.getEnvVars()))
                .build();

        scriptNatsPublisher.publishScript(input.getMachineId(), message);

        log.info("Dispatched script executionId={} scriptId={} machineId={} shell={} privilegeLevel={}",
                executionId, input.getScriptId(), input.getMachineId(), script.getShell(), input.getPrivilegeLevel());
        return new Dispatched(DispatchResponse.builder().executionId(executionId).build(),
                List.of(input.getMachineId()), detailsOfRun(executionId, script, input.getEnvVars(), input.getArgs()));
    }

    public DispatchResponse batchRunScript(BatchRunScriptInput input, String initiatedBy, ExecutionSource source) {
        AuditCall auditCall = auditCallOfRun(input.getScriptId(), input.getMachineIds(), input.getPrivilegeLevel(),
                source, input.getEnvVars(), draftDetails(input));
        return auditedMethodRunner.run(auditCall, () -> dispatchToDevices(input, initiatedBy, source)).response();
    }

    private Dispatched dispatchToDevices(BatchRunScriptInput input, String initiatedBy, ExecutionSource source) {
        timeoutValidator.validate(input.getTimeoutSeconds());
        ScriptEnvVarMapper.validate(input.getEnvVars());
        List<String> machineIds = input.getMachineIds().stream().distinct().toList();

        // Verify every target up front — reject the whole batch if any is unknown,
        // so we never half-dispatch.
        deviceService.verifyDispatchable(machineIds);

        // Resolve the saved script once; every machine shares it. An unsaved draft replaces only
        // its body and shell, so the run keeps the script's stored env vars.
        ScriptResponse script = withDraft(scriptService.get(input.getScriptId()), input.getScriptBody(), input.getShell());
        String executionId = UUID.randomUUID().toString();

        DispatchResponse response = dispatchBatch(executionId, script, machineIds, input.getPrivilegeLevel(),
                input.getArgs(), input.getTimeoutSeconds(), input.getEnvVars(), initiatedBy, source);
        Map<String, Object> details = detailsOfRun(executionId, script, input.getEnvVars(), input.getArgs());
        if (StringUtils.hasText(input.getScriptBody())) {
            details.put("shell", script.getShell());
        }
        return new Dispatched(response, machineIds, details);
    }

    /**
     * Ad-hoc run of a saved schedule: fan every ACTIVE script the schedule references out
     * to every assigned device over core NATS as ONE
     * {@link ScriptScheduleExecutionMessage} per machine (the whole script list is
     * batched into a single wire payload — subject
     * {@code machine.{machineId}.script-schedule-execution}). The whole run shares a
     * single {@code executionId} across all scripts and machines; each leaf
     * {@code ScriptExecution} row is disambiguated by {@code scriptId} and the header
     * {@link ScheduleScriptExecution} record ties them all together.
     *
     * <p>Only ACTIVE scripts are dispatched; scripts the schedule has outlived
     * (deleted/archived) are skipped, not fatal. Throws {@link BadRequestException} only
     * when there is genuinely nothing to run — no scripts, no assigned devices, or none
     * of the referenced scripts are runnable — so we never mint a hollow executionId that
     * correlates to no execution rows.
     */
    public DispatchResponse runSchedule(String scheduleId, String initiatedBy) {
        AuditCall auditCall = AuditCall.of(SCRIPT_SCHEDULE_RUN, scheduleId)
                .withCompare(false)
                .withDeviceIdOf(result -> result instanceof Dispatched run ? onlyDevice(run.machineIds()) : null)
                .withDetailsFromResult(result -> result instanceof Dispatched run ? run.auditDetails() : Map.of());
        return auditedMethodRunner.run(auditCall, () -> dispatchSchedule(scheduleId, initiatedBy)).response();
    }

    private Dispatched dispatchSchedule(String scheduleId, String initiatedBy) {
        // Tenant-scoped lookup; throws if the schedule is missing or soft-deleted.
        ScriptScheduleResponse schedule = scheduleScriptService.get(scheduleId);

        List<String> scriptIds = schedule.getScriptIds();
        if (scriptIds == null || scriptIds.isEmpty()) {
            throw new BadRequestException("Schedule has no scripts to run: " + scheduleId);
        }

        List<String> machineIds = scheduleScriptDeviceService.getMachineIds(scheduleId);
        if (machineIds.isEmpty()) {
            throw new BadRequestException("Schedule has no assigned devices: " + scheduleId);
        }

        // Verify every target up front — reject the whole run if any is unknown,
        // so we never half-dispatch across the schedule's scripts.
        deviceService.verifyDispatchable(machineIds);

        // Resolve every referenced script in ONE query (no N+1). Only ACTIVE scripts are
        // dispatched; a schedule can outlive some of its scripts (deleted/archived), and
        // those are skipped rather than failing the run.
        Map<String, ScriptResponse> scriptsById = scriptService.getScriptsByIds(scriptIds).stream()
                .filter(script -> ScriptStatus.ACTIVE.equals(script.getStatus()))
                .collect(Collectors.toMap(ScriptResponse::getId, Function.identity(), (a, b) -> a));

        // Preserve run order; dedup (a shared executionId can't carry the same
        // scriptId twice on one machine — the leaf unique key would collide).
        List<ScriptResponse> runnableScripts = scriptIds.stream().distinct()
                .map(scriptsById::get).filter(Objects::nonNull).toList();
        List<String> skippedIds = scriptIds.stream().distinct().filter(id -> !scriptsById.containsKey(id)).toList();
        if (!skippedIds.isEmpty()) {
            log.warn("Schedule run scheduleId={} skipping non-runnable scripts (missing/deleted/archived): {}",
                    scheduleId, skippedIds);
        }
        if (runnableScripts.isEmpty()) {
            throw new BadRequestException("Schedule has no runnable scripts: " + scheduleId);
        }

        String executionId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        // 1. Header: one ScheduleScriptExecution row per fire — aggregate-state only
        //    (status/finishedAt). What was attempted is derivable from the leaves below.
        //    Persisted BEFORE the leaves + NATS publish so the fact of the fire is durably
        //    recorded even if downstream persistence/publish fails midway.
        String tenantId = tenantIdProvider.getTenantId();
        Map<String, String> organizationByMachine = machineRepository.findCurrentOrganizationIds(tenantId, machineIds);
        scheduleScriptExecutionRepository.save(ScheduleScriptExecution.builder()
                .tenantId(tenantId)
                .executionId(executionId)
                .scheduleId(scheduleId)
                .initiatedBy(initiatedBy)
                .status(ExecutionStatus.RUNNING)
                .totalMachineCount(machineIds.size())
                .organizationIds(MachineOrganizationLookup.distinctOrganizations(organizationByMachine, machineIds))
                .dispatchedAt(now)
                .build());

        // 2. Leaves: N × M ScriptExecution rows (persist per-script batch), so the watchdog
        //    and per-(script, machine) history keep working exactly as before.
        //    runSchedule is always schedule-triggered — a technician clicked "Run now" on the
        //    schedule; source stays SCHEDULED (the fire is a schedule fire, initiator distinguishes
        //    who kicked it) rather than MANUAL.
        for (ScriptResponse script : runnableScripts) {
            scriptExecutionService.createBatch(executionId, script.getId(), scheduleId, machineIds,
                    script.getPrivilegeLevel(),
                    effectiveTimeout(null, script.getDefaultTimeoutSeconds()),
                    initiatedBy, ExecutionSource.SCHEDULED);
        }

        // 3. Build the batched agent payload once — shared across every target machine. Per-script
        //    custom params (args/env) override the script's stored defaults for THIS schedule only.
        Map<String, ScheduledScriptCustomParams> customParamsByScriptId = customParamsByScriptId(schedule);
        List<ScriptScheduleExecutionItem> scheduledScripts = runnableScripts.stream()
                .map(script -> {
                    ScheduledScriptCustomParams cp = customParamsByScriptId.get(script.getId());
                    List<String> effectiveArgs = cp != null && cp.getArgs() != null
                            ? cp.getArgs() : script.getDefaultArgs();
                    List<ScriptEnvVar> effectiveEnv = cp != null && cp.getEnvVars() != null
                            ? cp.getEnvVars() : mergeEnvVars(script.getEnvVars(), null);
                    List<ScriptEnvVar> sealedEnv = sealed(effectiveEnv);
                    return ScriptScheduleExecutionItem.builder()
                            .scriptId(script.getId())
                            .code(script.getScriptBody())
                            .shell(script.getShell())
                            .privilegeLevel(script.getPrivilegeLevel())
                            .args(ScriptArgsTokenizer.tokenize(effectiveArgs))
                            .timeoutSeconds(script.getDefaultTimeoutSeconds())
                            .envVars(sealedEnv)
                            .build();
                })
                .toList();

        // 4. Fan out: ONE message per machine (vs. the old N-per-machine). subject:
        //    machine.{machineId}.script-schedule-execution.
        machineIds.forEach(machineId -> {
            ScriptScheduleExecutionMessage message = ScriptScheduleExecutionMessage.builder()
                    .executionId(executionId)
                    .scheduleId(scheduleId)
                    .initiatedBy(initiatedBy)
                    .scripts(scheduledScripts)
                    .build();
            ScriptScheduleDeliverySeed seed = seed(schedule, machineId, message);
            deliveryRouter.dispatch(seed);
        });

        log.info("Dispatched schedule run scheduleId={} executionId={} scripts={} machines={}",
                scheduleId, executionId, runnableScripts.size(), machineIds.size());
        return new Dispatched(DispatchResponse.builder().executionId(executionId).build(), machineIds,
                Map.of("executionIds", List.of(executionId), "machineIds", machineIds,
                        "scriptIds", runnableScripts.stream().map(ScriptResponse::getId).toList()));
    }

    private static AuditCall auditCallOfRun(String scriptId, List<String> machineIds, PrivilegeLevel privilegeLevel,
                                            ExecutionSource source, List<ScriptEnvVarInput> envVars,
                                            Map<String, Object> draft) {
        Map<String, Object> asked = new HashMap<>(draft);
        asked.put("machineIds", machineIds);
        asked.put("privilegeLevel", privilegeLevel);
        asked.put("source", source);
        return AuditCall.of(SCRIPT_RUN, scriptId)
                .withCompare(false)
                .withDeviceIdOf(result -> onlyDevice(result instanceof Dispatched run ? run.machineIds() : machineIds))
                .withDetailsFromResult(result -> {
                    Map<String, Object> details = new HashMap<>(asked);
                    details.putAll(result instanceof Dispatched run
                            ? run.auditDetails() : Map.of("envVarNames", overriddenEnvVarNames(null, envVars)));
                    return details;
                });
    }

    private static Map<String, Object> draftDetails(BatchRunScriptInput input) {
        Map<String, Object> details = new HashMap<>();
        if (StringUtils.hasText(input.getScriptBody())) {
            details.put("unsavedDraft", true);
            details.put("shell", input.getShell());
        }
        return details;
    }

    private static String onlyDevice(List<String> machineIds) {
        return machineIds.size() == 1 ? machineIds.getFirst() : null;
    }

    private static Map<String, Object> detailsOfRun(String executionId, ScriptResponse script,
                                                    List<ScriptEnvVarInput> envVars, List<String> args) {
        Map<String, Object> details = new HashMap<>();
        details.put("executionIds", List.of(executionId));
        details.put("envVarNames", overriddenEnvVarNames(script.getEnvVars(), envVars));
        boolean argsOverridden = args != null && !ScriptArgsTokenizer.tokenize(args)
                .equals(ScriptArgsTokenizer.tokenize(Objects.requireNonNullElse(script.getDefaultArgs(), List.of())));
        details.put("argsOverridden", argsOverridden ? true : null);
        return details;
    }

    private static List<String> overriddenEnvVarNames(List<ScriptEnvVarInput> stored, List<ScriptEnvVarInput> asked) {
        if (asked == null) {
            return List.of();
        }
        Map<String, ScriptEnvVarInput> storedByName = stored == null ? Map.of() : stored.stream()
                .collect(Collectors.toMap(ScriptEnvVarInput::getName, Function.identity(), (_, last) -> last));
        return asked.stream()
                .filter(envVar -> envVar.getName() != null && !(envVar.isSecret() && envVar.getValue() == null))
                .filter(envVar -> overrides(storedByName.get(envVar.getName()), envVar))
                .map(ScriptEnvVarInput::getName)
                .distinct()
                .toList();
    }

    private static boolean overrides(ScriptEnvVarInput stored, ScriptEnvVarInput asked) {
        return stored == null || stored.isSecret() != asked.isSecret()
                || !Objects.equals(stored.getValue(), asked.getValue());
    }

    // the delivery engine stores the batch: its secrets stay encrypted until the wire form
    private List<ScriptEnvVar> sealed(List<ScriptEnvVar> envVars) {
        ScriptSecretSealer sealer = secretSealer.getIfAvailable();
        return sealer == null ? envVars : sealer.seal(envVars);
    }

    // the schedule's own rule for a machine that is not online travels with the batch
    private static ScriptScheduleDeliverySeed seed(ScriptScheduleResponse schedule, String machineId,
                                                   ScriptScheduleExecutionMessage message) {
        ScheduleOfflineRule rule = ScheduleOfflineRule.of(schedule.getTrigger(), schedule.getOfflineBehavior(), schedule.getReconnectWindowSeconds());
        return ScriptScheduleDeliverySeed.withRule(machineId, message, rule);
    }

    private DispatchResponse dispatchBatch(String executionId, ScriptResponse script, List<String> machineIds,
                                           PrivilegeLevel privilegeLevel, List<String> argsOverride,
                                           Integer timeoutOverride, List<ScriptEnvVarInput> envVarsOverride,
                                           String initiatedBy, ExecutionSource source) {
        Integer timeoutSeconds = effectiveTimeout(timeoutOverride, script.getDefaultTimeoutSeconds());

        // Persist the effective timeout per row so the watchdog can derive a
        // per-execution stuck-threshold from it.
        scriptExecutionService.createBatch(executionId, script.getId(), null, machineIds, privilegeLevel, timeoutSeconds, initiatedBy, source);

        List<String> args = ScriptArgsTokenizer.tokenize(argsOverride != null ? argsOverride : script.getDefaultArgs());
        List<ScriptEnvVar> envVars = mergeEnvVars(script.getEnvVars(), envVarsOverride);

        // Fan out the same script (shared executionId) to every machine.
        machineIds.forEach(machineId -> scriptNatsPublisher.publishScript(machineId,
                ScriptMessage.builder()
                        .executionId(executionId)
                        .scriptId(script.getId())
                        .machineId(machineId)
                        .code(script.getScriptBody())
                        .shell(script.getShell())
                        .privilegeLevel(privilegeLevel)
                        .args(args)
                        .timeoutSeconds(timeoutSeconds)
                        .envVars(envVars)
                        .build()));

        log.info("Dispatched batch script executionId={} scriptId={} machines={} shell={} privilegeLevel={}",
                executionId, script.getId(), machineIds.size(), script.getShell(), privilegeLevel);
        return DispatchResponse.builder()
                .executionId(executionId)
                .build();
    }

    private static ScriptResponse withDraft(ScriptResponse script, String draftBody, ScriptShell draftShell) {
        if (!StringUtils.hasText(draftBody)) {
            return script;
        }
        ScriptShell shell = draftShell != null ? draftShell : script.getShell();
        return script.toBuilder()
                .scriptBody(draftBody)
                .shell(shell)
                .build();
    }

    private static Integer effectiveTimeout(Integer override, Integer scriptDefault) {
        return override != null ? override : scriptDefault;
    }

    private static Map<String, ScheduledScriptCustomParams> customParamsByScriptId(ScriptScheduleResponse schedule) {
        List<ScheduledScriptCustomParams> customParams = schedule.getScriptCustomParams();
        if (customParams == null || customParams.isEmpty()) {
            return Map.of();
        }
        return customParams.stream()
                .filter(cp -> cp.getScriptId() != null)
                .collect(Collectors.toMap(ScheduledScriptCustomParams::getScriptId, Function.identity(), (a, b) -> b));
    }

    private List<ScriptEnvVar> mergeEnvVars(List<ScriptEnvVarInput> base, List<ScriptEnvVarInput> overrides) {
        Map<String, ScriptEnvVar> byName = new LinkedHashMap<>();
        putEnvVars(byName, base);
        putEnvVars(byName, overrides);
        return byName.isEmpty() ? null : new ArrayList<>(byName.values());
    }

    private record Dispatched(DispatchResponse response, List<String> machineIds, Map<String, Object> auditDetails) {
    }

    private static void putEnvVars(Map<String, ScriptEnvVar> target, List<ScriptEnvVarInput> envVars) {
        if (envVars == null) {
            return;
        }
        for (ScriptEnvVarInput e : envVars) {
            if (e.getName() == null) {
                continue;
            }
            if (e.getValue() == null && e.isSecret()) {
                continue;
            }
            target.put(e.getName(), ScriptEnvVar.builder()
                    .name(e.getName())
                    .value(e.getValue() == null ? "" : e.getValue())
                    .secret(e.isSecret())
                    .build());
        }
    }
}
