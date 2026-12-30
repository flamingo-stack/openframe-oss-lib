package com.openframe.data.nats.delivery.route;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditSystemActor;
import com.openframe.data.document.clientconfiguration.ClientFeatureFlag;
import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.toolagent.IntegratedToolAgent;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatch;
import com.openframe.delivery.audit.DeliveryAuditEntries;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.openframe.data.document.audit.AuditAction.DEVICE_CLIENT_UPDATE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_FEATURE_FLAGS_SET;
import static com.openframe.data.document.audit.AuditAction.DEVICE_TOOL_AGENT_INSTALL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_TOOL_AGENT_REINSTALL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_TOOL_AGENT_UPDATE;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_INSTALL;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_RESTART;
import static com.openframe.data.document.audit.AuditDetailKey.DEVICE_COUNT;
import static com.openframe.data.document.audit.AuditDetailKey.FLAGS;
import static com.openframe.data.document.audit.AuditDetailKey.OS_UPDATE_POLICY_ID;
import static com.openframe.data.document.audit.AuditDetailKey.REQUEST_ID;
import static com.openframe.data.document.audit.AuditDetailKey.START_AT;
import static com.openframe.data.document.audit.AuditDetailKey.VERSION;
import static com.openframe.data.document.audit.AuditSystemActor.CLIENT_FEATURE_FLAGS_ROLLOUT;
import static com.openframe.data.document.audit.AuditSystemActor.CLIENT_UPDATE_ROLLOUT;
import static com.openframe.data.document.audit.AuditSystemActor.OS_UPDATE_POLICY_INSTALL;
import static com.openframe.data.document.audit.AuditSystemActor.OS_UPDATE_RESTART_DEADLINE;
import static com.openframe.data.document.audit.AuditSystemActor.TOOL_AGENT_UPDATE_ROLLOUT;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.nats.delivery.route.DeviceCommandSender.UNREACHABLE;

@Component
@RequiredArgsConstructor
public class NatsAudit {

    private static final String NOT_AVAILABLE_FOR_EVERY_MACHINE =
            "this command is not available for all devices at once, so it was sent to no device";
    private static final String RESTART_DROPPED = "the device did not restart in time";
    private static final String INSTALL_WINDOW_PASSED =
            "the device did not receive the command before its install window ended";

    private final AuditedMethodRunner auditedMethodRunner;
    private final AuditRecorder auditRecorder;

    public String parentEventId() {
        return auditRecorder.parentEventId();
    }

    public String rootEventId() {
        return auditRecorder.rootEventId();
    }

    public boolean installToolAgent(String machineId, IntegratedToolAgent toolAgent, boolean reinstall,
                                    BooleanSupplier work) {
        AuditAction action = reinstall ? DEVICE_TOOL_AGENT_REINSTALL : DEVICE_TOOL_AGENT_INSTALL;
        return sendToolAgentCommand(action, machineId, toolAgent, Map.of(), work);
    }

    private boolean sendToolAgentCommand(AuditAction action, String machineId, IntegratedToolAgent toolAgent,
                                         Map<String, Object> details, BooleanSupplier work) {
        String toolAgentKey = toolAgent.getKey();
        AuditCall auditCall = AuditCall.of(action, toolAgentKey, details)
                .withCompare(false)
                .withStoreIf(Boolean.TRUE::equals)
                .withTargetNameOf(_ -> toolAgentKey)
                .withDeviceIdOf(_ -> machineId);
        boolean sent = auditedMethodRunner.run(auditCall, work::getAsBoolean);
        if (!sent) {
            AuditEntry entry = notSentEntryOf(action, machineId, details)
                    .targetId(toolAgentKey)
                    .targetName(toolAgentKey)
                    .deviceId(machineId)
                    .build();
            auditRecorder.record(entry);
        }
        return sent;
    }

    private static AuditEntry.AuditEntryBuilder notSentEntryOf(AuditAction action, String machineId,
                                                               Map<String, Object> details) {
        boolean everyMachine = machineId == null;
        return AuditEntry.builder()
                .action(action)
                .outcome(everyMachine ? AuditOutcome.FAILURE : AuditOutcome.REFUSED)
                .reason(everyMachine ? NOT_AVAILABLE_FOR_EVERY_MACHINE : UNREACHABLE)
                .details(details);
    }

    public boolean updateToolAgent(String machineId, IntegratedToolAgent toolAgent, BooleanSupplier work) {
        Map<String, Object> details = Collections.singletonMap(VERSION.getKey(), toolAgent.getVersion());
        return sendToolAgentCommand(DEVICE_TOOL_AGENT_UPDATE, machineId, toolAgent, details, work);
    }

    public boolean updateClient(String machineId, OpenFrameClientConfiguration configuration,
                                BooleanSupplier work) {
        Map<String, Object> details = Collections.singletonMap(VERSION.getKey(), configuration.getVersion());
        return sendCommand(DEVICE_CLIENT_UPDATE, machineId, details, work);
    }

    private boolean sendCommand(AuditAction action, String machineId, Map<String, Object> details,
                                BooleanSupplier work) {
        boolean sent = auditedMethodRunner.runWhenChanged(action, DEVICE, machineId, details, work);
        if (!sent) {
            AuditEntry entry = notSentEntryOf(action, machineId, details)
                    .targetId(machineId)
                    .build();
            auditRecorder.record(entry);
        }
        return sent;
    }

    public boolean setFeatureFlags(String machineId, Map<String, ClientFeatureFlag> flags, BooleanSupplier work) {
        Map<String, Object> details = Map.of(FLAGS.getKey(), flagStates(flags));
        return sendCommand(DEVICE_FEATURE_FLAGS_SET, machineId, details, work);
    }

    private static List<String> flagStates(Map<String, ClientFeatureFlag> flags) {
        return flags.entrySet().stream()
                .map(flag -> flagState(flag.getKey(), flag.getValue()))
                .sorted()
                .toList();
    }

    private static String flagState(String name, ClientFeatureFlag flag) {
        String state = name + ":" + flag.isEnabled();
        return StringUtils.hasText(flag.getMinVersion()) ? state + ":" + flag.getMinVersion() : state;
    }

    public void rollOutToolAgent(IntegratedToolAgent toolAgent, BooleanSupplier work) {
        String jobKey = toolAgent.getKey() + ":" + toolAgent.getVersion();
        runAsJob(TOOL_AGENT_UPDATE_ROLLOUT, jobKey, () -> updateToolAgent(null, toolAgent, work));
    }

    private <R> R runAsJob(AuditSystemActor job, String jobKey, Supplier<R> work) {
        AuditContext jobContext = auditRecorder.context(AuditActor.system(job));
        return auditRecorder.runInContext(jobContext, () -> auditRecorder.runAsSystemJob(jobKey, work::get));
    }

    public void rollOutClientUpdate(OpenFrameClientConfiguration configuration, BooleanSupplier work) {
        runAsJob(CLIENT_UPDATE_ROLLOUT, configuration.getVersion(), () -> updateClient(null, configuration, work));
    }

    public boolean rollOutFeatureFlags(Map<String, ClientFeatureFlag> flags, BooleanSupplier work) {
        return runAsJob(CLIENT_FEATURE_FLAGS_ROLLOUT, String.join(",", flagStates(flags)),
                () -> setFeatureFlags(null, flags, work));
    }

    public OsUpdateInstallDispatch installOsUpdatesOfPolicy(OsUpdatePolicy policy, Set<String> machineIds,
                                                            Supplier<OsUpdateInstallDispatch> work) {
        String machineId = machineIds.size() == 1 ? machineIds.iterator().next() : null;
        AuditCall auditCall = AuditCall.of(OS_UPDATE_INSTALL, DEVICE, machineId, Map.of())
                .withCompare(false)
                .withStoreIf(result -> ((OsUpdateInstallDispatch) result).getDeviceCount() > 0)
                .withDetailsOf(result -> installDetailsOf(policy, machineId, (OsUpdateInstallDispatch) result));
        return runAsJob(OS_UPDATE_POLICY_INSTALL, policy.getId(), () -> auditedMethodRunner.run(auditCall, work::get));
    }

    private static Map<String, Object> installDetailsOf(OsUpdatePolicy policy, String machineId,
                                                        OsUpdateInstallDispatch sent) {
        Map<String, Object> details = new HashMap<>();
        details.put(OS_UPDATE_POLICY_ID.getKey(), policy.getId());
        if (sent != null) {
            details.put(REQUEST_ID.getKey(), sent.getRequestId());
            details.put(DEVICE_COUNT.getKey(), machineId == null ? sent.getDeviceCount() : null);
        }
        return details;
    }

    public void recordInstallWindowPassed(OsUpdateInstallRequestDevice command) {
        AuditContext policyContext = auditRecorder.context(AuditActor.system(OS_UPDATE_POLICY_INSTALL))
                .withParent(command.getParentEventId(), command.getRootEventId());
        AuditEntry entry = DeliveryAuditEntries.endOf(DeliveryType.OS_UPDATE_INSTALL, command.getRequestId(),
                command.getMachineId(), command.getTenantId(), AuditOutcome.FAILURE, INSTALL_WINDOW_PASSED);
        auditRecorder.record(entry, policyContext);
    }

    public void restartAtDeadline(String machineId, String requestId, Instant deadlineAt, Runnable work) {
        Map<String, Object> details = Map.of(
                REQUEST_ID.getKey(), requestId,
                START_AT.getKey(), deadlineAt);
        AuditContext deadlineContext = auditRecorder.context(AuditActor.system(OS_UPDATE_RESTART_DEADLINE));
        auditRecorder.runInContext(deadlineContext, () -> auditRecorder.runAsSystemJob(requestId,
                () -> runRestart(machineId, details, work)));
    }

    private void runRestart(String machineId, Map<String, Object> details, Runnable work) {
        AuditCall auditCall = AuditCall.of(OS_UPDATE_RESTART, machineId, details).withCompare(false);
        auditedMethodRunner.runWithoutResult(auditCall, work);
    }

    public void askToRestart(Runnable work) {
        auditRecorder.runInContext(auditRecorder.context().withoutParent(), work);
    }

    public void restartNow(DeviceOsState deviceOsState, String requestId, Runnable work) {
        String machineId = deviceOsState.getMachineId();
        AuditActor device = AuditActor.fromAgent(machineId, List.of(), deviceOsState.getTenantId());
        Map<String, Object> details = Map.of(REQUEST_ID.getKey(), requestId);
        auditRecorder.runInContext(auditRecorder.context(device), () -> runRestart(machineId, details, work));
    }

    public void recordRestartDropped(MachineDelivery restart) {
        String machineId = restart.getMachineId();
        String tenantId = restart.getTenantId();
        AuditContext deviceContext = auditRecorder
                .context(AuditActor.fromAgent(machineId, List.of(), tenantId))
                .withParent(restart.getParentEventId(), restart.getRootEventId());
        AuditEntry entry = DeliveryAuditEntries.endOf(restart.getType(), restart.getTargetId(), machineId, tenantId,
                AuditOutcome.FAILURE, RESTART_DROPPED);
        auditRecorder.record(entry, deviceContext);
    }
}
