package com.openframe.client.service.auth;

import com.openframe.audit.ActionOutcome;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditOutcomeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.ExecutionAuditEntries;
import com.openframe.audit.NoAnswerReason;
import com.openframe.audit.targets.ScheduleRemovals;
import com.openframe.client.dto.agent.AgentRegistrationRequest;
import com.openframe.client.dto.agent.AgentRegistrationResponse;
import com.openframe.client.service.installer.InstallerTicketService.IssuedTicket;
import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.agentkey.AgentKeyResponse;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditDetailKey;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditSystemActor;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.software.PackageAutoUpdatePolicy;
import com.openframe.data.document.rmm.software.PackageUpdateRequest;
import com.openframe.data.document.rmm.software.SoftwareBundle;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import com.openframe.delivery.audit.DeliveryAuditEntries;
import com.openframe.delivery.audit.DeliveryFailureReason;
import lombok.RequiredArgsConstructor;
import lombok.With;
import org.apache.commons.lang3.Strings;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.openframe.data.document.audit.AuditAction.AGENT_LOG_KEY_VIEW;
import static com.openframe.data.document.audit.AuditAction.DEVICE_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_CLIENT_SECRET_REPLACE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_FIRST_CONNECTION_START;
import static com.openframe.data.document.audit.AuditAction.DEVICE_ORGANIZATION_CHANGE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_PACKAGE_MANAGER_INSTALL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REINSTALL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_UNINSTALL;
import static com.openframe.data.document.audit.AuditAction.REGISTRATION_TICKET_ISSUE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_RUN;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_ADOPT;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_AUTO_UPDATE_DISABLE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_INSTALL;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_RUN;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TAG_CREATE;
import static com.openframe.data.document.audit.AuditAction.TAG_UPDATE;
import static com.openframe.data.document.audit.AuditActorType.DEVICE;
import static com.openframe.data.document.audit.AuditDetailKey.BUNDLE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_HOSTNAME;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_ORGANIZATION_ID;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_USER_ID;
import static com.openframe.data.document.audit.AuditDetailKey.ENTITY_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.EXECUTION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.GRANT_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.KEY;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_ID;
import static com.openframe.data.document.audit.AuditDetailKey.OS_UPDATE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.PACKAGES;
import static com.openframe.data.document.audit.AuditDetailKey.PLATFORM;
import static com.openframe.data.document.audit.AuditDetailKey.REGISTRATION_TICKET_ID;
import static com.openframe.data.document.audit.AuditDetailKey.SCRIPT_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.SOFTWARE_ACTION;
import static com.openframe.data.document.audit.AuditDetailKey.TAGS;
import static com.openframe.data.document.audit.AuditDetailKey.VALUES;
import static com.openframe.data.document.audit.AuditDetailKey.VERSION;
import static com.openframe.data.document.audit.AuditDetailKey.VIA;
import static com.openframe.data.document.audit.AuditSystemActor.DELIVERY_SWEEP;
import static com.openframe.data.document.audit.AuditSystemActor.OS_UPDATE_INSTALL_SWEEP;
import static com.openframe.data.document.audit.AuditSystemActor.PACKAGE_AUTO_UPDATE;
import static com.openframe.data.document.audit.AuditSystemActor.PACKAGE_MANAGER_BOOTSTRAP;
import static com.openframe.data.document.audit.AuditSystemActor.SCRIPT_SCHEDULE_FIRE;
import static com.openframe.data.document.audit.AuditSystemActor.SOFTWARE_BUNDLE_DISPATCH;
import static com.openframe.data.document.audit.AuditSystemActor.SOFTWARE_SCHEDULE_FIRE;
import static com.openframe.data.model.audit.AuditConstants.ONCE_WINDOW;
import static com.openframe.delivery.audit.DeliveryAudit.NOT_SUPPORTED;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

@Component
@RequiredArgsConstructor
public class AgentAudit {

    private static final String AGENT_CLIENT_PREFIX = "agent_";
    private static final String NO_RUNNABLE_SCRIPT = "the schedule has no script that can run on its devices";
    private static final String NO_RUNNABLE_PACKAGE = "the schedule has no package that can be sent to its devices";
    private static final String NOT_ONLINE_IN_TIME = "the device was not online in time for the run";
    private static final String NO_PACKAGE_FOR_DEVICE = "no package of the bundle can be sent to the device";
    private static final String RUN_SUPERSEDED = "a newer update request replaced this one";
    private static final String OS_UPDATE_NOT_INSTALLED = "the device could not install the update";
    private static final String OS_UPDATE_NOT_STARTED = "the device did not start the install";
    private static final String OS_UPDATE_FAILED_AT_RESTART = "the update failed during the device's restart";

    private final AuditRecorder auditRecorder;
    private final AuditOutcomeResolver outcomeResolver;
    private final AuditedMethodRunner auditedMethodRunner;
    private final DeliveryFailureReason deliveryFailureReason;

    public static final class Registration {

        private final Map<String, Object> details = new HashMap<>();

        public void organizationResolved(String claimed, String resolved) {
            if (!claimed.equals(resolved)) {
                details.put(CLAIMED_ORGANIZATION_ID.getKey(), claimed);
            }
        }

        public void tagsAssigned(List<String> tags) {
            if (!tags.isEmpty()) {
                details.put(TAGS.getKey(), tags);
            }
        }
    }

    public IssuedTicket issueRegistrationTicket(String platform, String clientIp, Supplier<IssuedTicket> issue) {
        AuditCall auditCall = AuditCall.of(REGISTRATION_TICKET_ISSUE, null, Map.of())
                .withTargetIdOf(issued -> ((IssuedTicket) issued).installCode().getId())
                .withDetailsOf(issued -> issued instanceof IssuedTicket ticket
                        ? Map.of(
                                REGISTRATION_TICKET_ID.getKey(), ticket.ticketId(),
                                PLATFORM.getKey(), platform)
                        : Map.of(PLATFORM.getKey(), platform))
                .withRepeatKey(clientIp)
                .withActorOf(_ -> AuditActor.system());
        return auditedMethodRunner.run(auditCall, issue::get);
    }

    public AgentRegistrationResponse register(String machineId, RegistrationCredential credential,
                                              AgentRegistrationRequest request,
                                              Function<Registration, AgentRegistrationResponse> register) {
        Registration registration = registrationOf(credential, request);
        return auditedMethodRunner.run(DEVICE_REGISTER, machineId, registration.details,
                () -> register.apply(registration));
    }

    private static Registration registrationOf(RegistrationCredential credential, AgentRegistrationRequest request) {
        Registration registration = new Registration();
        registration.details.putAll(credential.auditDetails());
        if (isNotBlank(request.getUserId())) {
            registration.details.put(CLAIMED_USER_ID.getKey(), request.getUserId());
        }
        return registration;
    }

    public AgentRegistrationResponse reinstall(String machineId, List<String> roles, RegistrationCredential credential,
                                               AgentRegistrationRequest request,
                                               Function<Registration, AgentRegistrationResponse> reinstall) {
        AuditContext deviceContext = auditRecorder.context(AuditActor.fromAgent(machineId, roles, null));
        Registration registration = registrationOf(credential, request);
        AuditCall auditCall = AuditCall.of(DEVICE_REINSTALL, machineId, registration.details)
                .withStoreIfUnchanged(_ -> true);
        return auditRecorder.runInContext(deviceContext, () -> auditedMethodRunner.run(auditCall,
                () -> reinstall.apply(registration)));
    }

    public void replaceClientSecret(String machineId, Runnable replace) {
        AuditCall auditCall = AuditCall.of(DEVICE_CLIENT_SECRET_REPLACE, machineId).withStoreIfUnchanged(_ -> true);
        auditedMethodRunner.runWithoutResult(auditCall, replace);
    }

    public void recordRegistrationRefused(AuditAction action, String machineId, String reason,
                                          AgentRegistrationRequest request) {
        AuditVia via = machineId == null ? AuditVia.REGISTER : AuditVia.REINSTALL;
        Map<String, Object> details = new HashMap<>();
        details.put(VIA.getKey(), via.getValue());
        details.put(CLAIMED_HOSTNAME.getKey(), request.getHostname());
        details.put(CLAIMED_ORGANIZATION_ID.getKey(), request.getOrganizationId());
        String deviceKey = Objects.requireNonNullElse(machineId,
                request.getOrganizationId() + ":" + request.getHostname());
        auditRecorder.recordOnce(AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.REFUSED)
                .reason(reason)
                .targetId(machineId)
                .details(details)
                .build(), via.getValue() + ":" + deviceKey);
    }

    public void recordOrganizationChange(Machine machine, String previousOrganizationId) {
        String organizationId = machine.getOrganizationId();
        auditRecorder.record(AuditEntry.builder()
                .action(DEVICE_ORGANIZATION_CHANGE)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(machine.getMachineId())
                .targetName(machine.deviceName())
                .organizationId(organizationId)
                .deviceId(machine.getMachineId())
                .changes(Map.of(ORGANIZATION_ID.getKey(), new AuditChange(previousOrganizationId, organizationId)))
                .build());
    }

    public void recordTagValuesAdded(Tag tag, List<String> valuesBefore) {
        auditRecorder.record(tagEventOf(TAG_UPDATE, tag)
                .details(Map.of(ENTITY_TYPE.getKey(), TagEntityType.DEVICE))
                .changes(Map.of(VALUES.getKey(), new AuditChange(valuesBefore, tag.getValues())))
                .build());
    }

    private static AuditEntry.AuditEntryBuilder tagEventOf(AuditAction action, Tag tag) {
        return AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(tag.getId())
                .targetName(tag.getKey());
    }

    public void recordTagCreated(Tag saved, String key) {
        Map<String, Object> details = new HashMap<>();
        details.put(ENTITY_TYPE.getKey(), TagEntityType.DEVICE);
        details.put(KEY.getKey(), key);
        details.put(VALUES.getKey(), saved.getValues());
        auditRecorder.record(tagEventOf(TAG_CREATE, saved).details(details).build());
    }

    public void recordSecretRefused(String machineId, AuditVia via, RuntimeException failure) {
        auditRecorder.recordOnce(AuditEntry.builder()
                .action(DEVICE_AUTH_FAIL)
                .targetId(machineId)
                .details(Map.of(VIA.getKey(), via.getValue())), failure, via.getValue() + ":" + machineId);
    }

    public void recordTokenFailure(String clientId, String grantType, RuntimeException failure) {
        ActionOutcome outcome = failure instanceof BadJwtException
                ? new ActionOutcome(AuditOutcome.REFUSED, failure.getMessage())
                : outcomeResolver.ofFailure(failure);
        String machineId = Strings.CS.removeStart(clientId, AGENT_CLIENT_PREFIX);
        auditRecorder.recordOnce(AuditEntry.builder()
                .action(DEVICE_AUTH_FAIL)
                .outcome(outcome.outcome())
                .reason(outcome.reason())
                .targetId(machineId)
                .details(Map.of(
                        VIA.getKey(), AuditVia.TOKEN.getValue(),
                        GRANT_TYPE.getKey(), grantType))
                .build(), grantType + ":" + Objects.requireNonNullElse(clientId, "-"));
    }

    private record FetchedLogKey(AgentKeyResponse key, boolean firstFetch) {
    }

    public AgentKeyResponse viewLogKey(Supplier<AgentKeyResponse> current,
                                       BiPredicate<String, AgentKeyResponse> markFetched) {
        String machineId = machineIdOf(auditRecorder.context().actor());
        AuditCall auditCall = AuditCall.of(AGENT_LOG_KEY_VIEW, null)
                .withStoreIf(fetched -> ((FetchedLogKey) fetched).firstFetch());
        return auditedMethodRunner.run(auditCall, () -> fetchKey(machineId, current, markFetched)).key();
    }

    private static String machineIdOf(AuditActor actor) {
        return actor.type() == DEVICE ? actor.id() : null;
    }

    private FetchedLogKey fetchKey(String machineId, Supplier<AgentKeyResponse> current,
                                   BiPredicate<String, AgentKeyResponse> markFetched) {
        AgentKeyResponse key = current.get();
        if (machineId == null || !auditedMethodRunner.isEnabled()) {
            return new FetchedLogKey(key, true);
        }
        return new FetchedLogKey(key, markFetched.test(machineId, key));
    }

    public void uninstall(String machineId, List<String> roles, String tenantId, Runnable uninstall) {
        AuditActor agent = AuditActor.fromAgent(machineId, roles, tenantId);
        AuditContext deviceContext = auditRecorder.context(agent);
        auditRecorder.runInContext(deviceContext,
                () -> auditedMethodRunner.run(DEVICE_UNINSTALL, machineId, uninstall));
    }

    public void recordScheduleRemovals(LifecycleChange change) {
        auditRecorder.recordAll(ScheduleRemovals.of(change));
    }

    public String parentEventId() {
        return auditRecorder.parentEventId();
    }

    public String rootEventId() {
        return auditRecorder.rootEventId();
    }

    public void recordFirstConnection(Machine machine) {
        String machineId = machine.getMachineId();
        AuditEntry entry = AuditEntry.builder()
                .action(DEVICE_FIRST_CONNECTION_START)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(machineId)
                .build();
        auditRecorder.record(entry, AuditActor.fromAgent(machineId, List.of(), machine.getTenantId()));
    }

    public String installPackageManager(Machine machine, PackageManagerType packageManager, String scriptId,
                                        Supplier<String> work) {
        String machineId = machine.getMachineId();
        AuditCall auditCall = AuditCall.of(DEVICE_PACKAGE_MANAGER_INSTALL, null)
                .withCompare(false)
                .withTenantIdOf(_ -> machine.getTenantId())
                .withTargetNameOf(_ -> packageManager.name())
                .withDeviceIdOf(_ -> machineId)
                .withDetailsOf(executionId -> Map.of(EXECUTION_IDS.getKey(), Collections.singletonList(executionId)));
        AuditContext bootstrapContext = auditRecorder.context(AuditActor.system(PACKAGE_MANAGER_BOOTSTRAP));
        return runAsJob(bootstrapContext, machineId + ":" + scriptId, auditCall, work);
    }

    private <R> R runAsJob(AuditContext jobContext, String jobKey, AuditCall auditCall, Supplier<R> work) {
        return auditRecorder.runInContext(jobContext, () -> auditRecorder.runAsSystemJob(jobKey,
                () -> auditedMethodRunner.run(auditCall, work::get)));
    }

    public record SentRuns(List<String> machineIds, List<String> executionIds, List<String> scriptsOrPackages) {

        public static SentRuns none() {
            return new SentRuns(List.of(), List.of(), List.of());
        }

        public static SentRuns merge(List<SentRuns> sentRuns) {
            return new SentRuns(
                    distinct(sentRuns, SentRuns::machineIds),
                    distinct(sentRuns, SentRuns::executionIds),
                    distinct(sentRuns, SentRuns::scriptsOrPackages));
        }

        private static List<String> distinct(List<SentRuns> sentRuns, Function<SentRuns, List<String>> values) {
            return sentRuns.stream()
                    .map(values)
                    .flatMap(List::stream)
                    .distinct()
                    .toList();
        }

        public boolean isEmpty() {
            return executionIds.isEmpty();
        }
    }

    private record ScheduleRun(AuditAction action, AuditSystemActor job, AuditDetailKey scriptsOrPackagesKey,
                               String nothingToRunReason, String scheduleId, String tenantId, String createdBy,
                               Map<String, Object> scheduleDetails, @With List<String> machineIds) {
    }

    public void runScriptSchedule(ScheduleScript schedule, List<String> machineIds, Supplier<SentRuns> work) {
        runSchedule(scheduleRunOf(schedule, machineIds), work);
    }

    private static ScheduleRun scheduleRunOf(ScheduleScript schedule, List<String> machineIds) {
        return new ScheduleRun(SCRIPT_SCHEDULE_RUN, SCRIPT_SCHEDULE_FIRE, SCRIPT_IDS, NO_RUNNABLE_SCRIPT,
                schedule.getId(), schedule.getTenantId(), schedule.getCreatedBy(), Map.of(), machineIds);
    }

    private void runSchedule(ScheduleRun run, Supplier<SentRuns> work) {
        String scheduleId = run.scheduleId();
        AuditCall auditCall = AuditCall.of(run.action(), scheduleId)
                .withCompare(false)
                .withStoreIf(result -> !((SentRuns) result).isEmpty())
                .withTenantIdOf(_ -> run.tenantId())
                .withDeviceIdOf(result -> onlyMachineOf(machinesOf(run, result)))
                .withDetailsOf(result -> detailsOf(run, result));
        AuditContext scheduleContext = scheduleContextOf(run);
        SentRuns sent = runAsJob(scheduleContext, scheduleId, auditCall, work);
        if (sent.isEmpty()) {
            AuditEntry entry = notSentEntryOf(run, AuditOutcome.REFUSED, run.nothingToRunReason());
            auditRecorder.recordOnce(entry, scheduleId, scheduleContext, ONCE_WINDOW);
        }
    }

    private AuditContext scheduleContextOf(ScheduleRun run) {
        return auditRecorder.context(AuditActor.system(run.job(), run.createdBy()));
    }

    private static AuditEntry notSentEntryOf(ScheduleRun run, AuditOutcome outcome, String reason) {
        return AuditEntry.builder()
                .action(run.action())
                .outcome(outcome)
                .reason(reason)
                .tenantId(run.tenantId())
                .targetId(run.scheduleId())
                .deviceId(onlyMachineOf(run.machineIds()))
                .details(detailsOf(run, null))
                .build();
    }

    private static List<String> machinesOf(ScheduleRun run, Object result) {
        return result instanceof SentRuns sent ? sent.machineIds() : run.machineIds();
    }

    private static String onlyMachineOf(List<String> machineIds) {
        return machineIds.size() == 1 ? machineIds.getFirst() : null;
    }

    private static Map<String, Object> detailsOf(ScheduleRun run, Object result) {
        Map<String, Object> details = new HashMap<>(run.scheduleDetails());
        details.put(MACHINE_IDS.getKey(), machinesOf(run, result));
        if (result instanceof SentRuns sent) {
            details.put(EXECUTION_IDS.getKey(), sent.executionIds());
            details.put(run.scriptsOrPackagesKey().getKey(), sent.scriptsOrPackages());
        }
        return details;
    }

    public void runSoftwareSchedule(SoftwareSchedule schedule, List<String> machineIds, Supplier<SentRuns> work) {
        runSchedule(scheduleRunOf(schedule, machineIds), work);
    }

    private static ScheduleRun scheduleRunOf(SoftwareSchedule schedule, List<String> machineIds) {
        Map<String, Object> scheduleDetails = Map.of(SOFTWARE_ACTION.getKey(), schedule.getAction());
        return new ScheduleRun(SOFTWARE_SCHEDULE_RUN, SOFTWARE_SCHEDULE_FIRE, PACKAGES, NO_RUNNABLE_PACKAGE,
                schedule.getId(), schedule.getTenantId(), schedule.getCreatedBy(), scheduleDetails, machineIds);
    }

    public void recordScheduleMissed(ScheduleScript schedule, List<String> machineIds) {
        recordMissed(scheduleRunOf(schedule, machineIds));
    }

    private void recordMissed(ScheduleRun run) {
        List<AuditEntry> entries = run.machineIds().stream()
                .map(machineId -> run.withMachineIds(List.of(machineId)))
                .map(missed -> notSentEntryOf(missed, AuditOutcome.FAILURE, NOT_ONLINE_IN_TIME))
                .toList();
        auditRecorder.runInContext(scheduleContextOf(run), () -> auditRecorder.recordAll(entries));
    }

    public void recordScheduleMissed(SoftwareSchedule schedule, List<String> machineIds) {
        recordMissed(scheduleRunOf(schedule, machineIds));
    }

    public void sendBundle(SoftwareBundle bundle, String machineId, Supplier<SentRuns> work) {
        AuditAction action = switch (bundle.getAction()) {
            case INSTALL -> SOFTWARE_INSTALL;
            case UPDATE -> SOFTWARE_UPDATE;
            case ADOPT -> SOFTWARE_ADOPT;
        };
        String bundleId = bundle.getId();
        AuditCall auditCall = AuditCall.of(action, null)
                .withCompare(false)
                .withStoreIf(result -> !((SentRuns) result).isEmpty())
                .withTenantIdOf(_ -> bundle.getTenantId())
                .withTargetNameOf(result -> packageNamesOf(bundle, result))
                .withDeviceIdOf(_ -> machineId)
                .withDetailsOf(result -> bundleDetailsOf(bundleId, result));
        AuditContext bundleContext = auditRecorder
                .context(AuditActor.system(SOFTWARE_BUNDLE_DISPATCH, bundle.getCreatedBy()))
                .withParent(bundle.getParentEventId(), bundle.getRootEventId());
        SentRuns sent = runAsJob(bundleContext, bundleId + ":" + machineId, auditCall, work);
        if (sent.isEmpty()) {
            AuditEntry entry = AuditEntry.builder()
                    .action(action)
                    .outcome(AuditOutcome.REFUSED)
                    .reason(NO_PACKAGE_FOR_DEVICE)
                    .tenantId(bundle.getTenantId())
                    .targetName(packageNamesOf(bundle, null))
                    .deviceId(machineId)
                    .details(bundleDetailsOf(bundleId, null))
                    .build();
            auditRecorder.record(entry, bundleContext);
        }
    }

    private static String packageNamesOf(SoftwareBundle bundle, Object result) {
        List<String> names = result instanceof SentRuns sent
                ? sent.scriptsOrPackages() : SoftwareBundlePackage.namesOf(bundle.getPackages());
        return String.join(", ", names);
    }

    private static Map<String, Object> bundleDetailsOf(String bundleId, Object result) {
        Map<String, Object> details = new HashMap<>();
        details.put(BUNDLE_IDS.getKey(), List.of(bundleId));
        if (result instanceof SentRuns sent) {
            details.put(EXECUTION_IDS.getKey(), sent.executionIds());
        }
        return details;
    }

    public record AutoUpdateOrder(String tenantId, String executionId, String packageName, String version,
                                  List<String> machineIds) {
    }

    public void orderAutoUpdate(AutoUpdateOrder order, Runnable work) {
        String executionId = order.executionId();
        String machineId = onlyMachineOf(order.machineIds());
        Map<String, Object> details = new HashMap<>();
        details.put(MACHINE_IDS.getKey(), machineId == null ? order.machineIds() : null);
        details.put(VERSION.getKey(), order.version());
        details.put(EXECUTION_IDS.getKey(), List.of(executionId));
        AuditCall auditCall = AuditCall.of(SOFTWARE_UPDATE, null, details)
                .withCompare(false)
                .withTargetNameOf(_ -> order.packageName())
                .withDeviceIdOf(_ -> machineId)
                .withTenantIdOf(_ -> order.tenantId());
        AuditContext orderContext = auditRecorder.context(AuditActor.system(PACKAGE_AUTO_UPDATE));
        auditRecorder.runInContext(orderContext, () -> auditRecorder.runAsSystemJob(executionId,
                () -> auditedMethodRunner.runWithoutResult(auditCall, work)));
    }

    public void recordAutoUpdateTurnedOff(PackageAutoUpdatePolicy policy, PackageUpdateRequest request) {
        AuditEntry entry = AuditEntry.builder()
                .action(SOFTWARE_AUTO_UPDATE_DISABLE)
                .outcome(AuditOutcome.SUCCESS)
                .tenantId(policy.getTenantId())
                .targetId(policy.getSoftwareId())
                .targetName(policy.getPackageName())
                .deviceId(policy.getMachineId())
                .build();
        recordAsChildOf(request.getParentEventId(), request.getRootEventId(), entry,
                AuditActor.system(PACKAGE_AUTO_UPDATE));
    }

    private void recordAsChildOf(String parentEventId, String rootEventId, AuditEntry entry, AuditActor actor) {
        AuditContext actorContext = auditRecorder.context(actor).withParent(parentEventId, rootEventId);
        auditRecorder.record(entry, actorContext);
    }

    public void recordRunEnd(ScriptExecution run) {
        recordEndReportedByDevice(run, ExecutionAuditEntries.endOf(run));
    }

    private void recordEndReportedByDevice(ScriptExecution run, AuditEntry entry) {
        AuditActor device = AuditActor.fromAgent(run.getMachineId(), List.of(), run.getTenantId());
        recordAsChildOf(run.getParentEventId(), run.getRootEventId(), entry, device);
    }

    public void recordRunSuperseded(ScriptExecution run) {
        recordEndReportedByDevice(run, ExecutionAuditEntries.failedEndOf(run, RUN_SUPERSEDED));
    }

    public void recordRunNotSupported(ScriptExecution run) {
        recordEndReportedByDevice(run, ExecutionAuditEntries.refusedEndOf(run, NOT_SUPPORTED));
    }

    public void recordRunExpired(ScriptExecution run, AuditSystemActor job, String reason) {
        recordAsChildOf(run.getParentEventId(), run.getRootEventId(), ExecutionAuditEntries.expiryOf(run, reason),
                AuditActor.system(job, run.getInitiatedBy()));
    }

    public void recordRunExpired(CommandExecution run, AuditSystemActor job, String reason) {
        recordAsChildOf(run.getParentEventId(), run.getRootEventId(), ExecutionAuditEntries.expiryOf(run, reason),
                AuditActor.system(job, run.getInitiatedBy()));
    }

    public void recordRunDeliveryFailed(ScriptExecution run, DeliveryType type, DeliveryFailure failure) {
        String reason = deliveryFailureReason.of(failure, type);
        if (failure == DeliveryFailure.AGENT_ERROR) {
            recordEndReportedByDevice(run, ExecutionAuditEntries.failedEndOf(run, reason));
        } else {
            recordRunExpired(run, DELIVERY_SWEEP, reason);
        }
    }

    public void recordForcedUpdateNotDelivered(PackageUpdateRequest request, String machineId, String targetId,
                                               DeliveryFailure failure) {
        String reason = deliveryFailureReason.of(failure, DeliveryType.PACKAGE_UPDATE);
        AuditEntry entry = DeliveryAuditEntries.endOf(DeliveryType.PACKAGE_UPDATE, targetId, machineId,
                request.getTenantId(), AuditOutcome.FAILURE, reason);
        AuditActor sweep = AuditActor.system(DELIVERY_SWEEP, request.getInitiatedBy());
        recordAsChildOf(request.getParentEventId(), request.getRootEventId(), entry, sweep);
    }

    public void recordOsUpdateInstalled(OsUpdateInstallRequestDevice command, String osUpdateId) {
        recordOsUpdateAnswer(command, osUpdateId, AuditOutcome.SUCCESS, null);
    }

    public void recordOsUpdateFailed(OsUpdateInstallRequestDevice command, String osUpdateId) {
        recordOsUpdateAnswer(command, osUpdateId, AuditOutcome.FAILURE, OS_UPDATE_NOT_INSTALLED);
    }

    public void recordOsUpdateNotStarted(OsUpdateInstallRequestDevice command, String osUpdateId) {
        recordOsUpdateAnswer(command, osUpdateId, AuditOutcome.FAILURE, OS_UPDATE_NOT_STARTED);
    }

    public void recordOsUpdateFailedAtRestart(OsUpdateInstallRequestDevice command, String osUpdateId) {
        recordOsUpdateAnswer(command, osUpdateId, AuditOutcome.FAILURE, OS_UPDATE_FAILED_AT_RESTART);
    }

    private void recordOsUpdateAnswer(OsUpdateInstallRequestDevice command, String osUpdateId,
                                      AuditOutcome outcome, String reason) {
        AuditActor device = AuditActor.fromAgent(command.getMachineId(), List.of(), command.getTenantId());
        AuditContext deviceContext = auditRecorder.context(device)
                .withParent(command.getParentEventId(), command.getRootEventId());
        String answerKey = command.getRequestId() + ":" + osUpdateId;
        auditRecorder.recordOnce(osUpdateEndOf(command, osUpdateId, outcome, reason), answerKey,
                deviceContext, ONCE_WINDOW);
    }

    private static AuditEntry osUpdateEndOf(OsUpdateInstallRequestDevice command, String osUpdateId,
                                            AuditOutcome outcome, String reason) {
        AuditEntry entry = DeliveryAuditEntries.endOf(DeliveryType.OS_UPDATE_INSTALL, command.getRequestId(),
                command.getMachineId(), command.getTenantId(), outcome, reason);
        Map<String, Object> details = new HashMap<>(entry.getDetails());
        details.put(OS_UPDATE_ID.getKey(), osUpdateId);
        return entry.toBuilder().details(details).build();
    }

    public void recordOsUpdateUnanswered(OsUpdateInstallRequestDevice command, String osUpdateId,
                                         Duration answerTimeout) {
        String reason = NoAnswerReason.after(answerTimeout.toSeconds());
        AuditEntry entry = osUpdateEndOf(command, osUpdateId, AuditOutcome.FAILURE, reason);
        recordAsChildOf(command.getParentEventId(), command.getRootEventId(), entry,
                AuditActor.system(OS_UPDATE_INSTALL_SWEEP, command.getRequestedBy()));
    }
}
