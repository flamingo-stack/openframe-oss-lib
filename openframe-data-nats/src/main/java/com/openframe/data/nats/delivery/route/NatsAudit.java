package com.openframe.data.nats.delivery.route;

import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.clientconfiguration.ClientFeatureFlag;
import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.document.toolagent.IntegratedToolAgent;
import com.openframe.data.model.audit.AuditEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static com.openframe.data.document.audit.AuditAction.DEVICE_CLIENT_UPDATE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_FEATURE_FLAGS_SET;
import static com.openframe.data.document.audit.AuditAction.DEVICE_TOOL_AGENT_INSTALL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_TOOL_AGENT_REINSTALL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_TOOL_AGENT_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.FLAGS;
import static com.openframe.data.document.audit.AuditDetailKey.TOOL_AGENT_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.VERSION;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.nats.delivery.route.DeviceCommandSender.UNREACHABLE;

@Component
@RequiredArgsConstructor
public class NatsAudit {

    private static final String NOT_AVAILABLE_FOR_EVERY_MACHINE =
            "this command is not available for all devices at once, so it was sent to no device";

    private final AuditedMethodRunner auditedMethodRunner;
    private final AuditRecorder auditRecorder;

    public boolean installToolAgent(String machineId, IntegratedToolAgent toolAgent, boolean reinstall,
                                    BooleanSupplier dispatch) {
        AuditAction action = reinstall ? DEVICE_TOOL_AGENT_REINSTALL : DEVICE_TOOL_AGENT_INSTALL;
        Map<String, Object> details = Map.of(TOOL_AGENT_IDS.getKey(), List.of(toolAgent.getKey()));
        return sendCommand(action, machineId, details, dispatch);
    }

    public boolean updateToolAgent(String machineId, IntegratedToolAgent toolAgent, BooleanSupplier dispatch) {
        Map<String, Object> details = new HashMap<>();
        details.put(TOOL_AGENT_IDS.getKey(), List.of(toolAgent.getKey()));
        details.put(VERSION.getKey(), toolAgent.getVersion());
        return sendCommand(DEVICE_TOOL_AGENT_UPDATE, machineId, details, dispatch);
    }

    public boolean updateClient(String machineId, OpenFrameClientConfiguration configuration,
                                BooleanSupplier dispatch) {
        Map<String, Object> details = new HashMap<>();
        details.put(VERSION.getKey(), configuration.getVersion());
        return sendCommand(DEVICE_CLIENT_UPDATE, machineId, details, dispatch);
    }

    public boolean setFeatureFlags(String machineId, Map<String, ClientFeatureFlag> flags, BooleanSupplier dispatch) {
        Map<String, Object> details = Map.of(FLAGS.getKey(), flagStates(flags));
        return sendCommand(DEVICE_FEATURE_FLAGS_SET, machineId, details, dispatch);
    }

    private static List<String> flagStates(Map<String, ClientFeatureFlag> flags) {
        return flags.entrySet().stream()
                .map(flag -> flag.getKey() + ":" + flag.getValue().isEnabled())
                .sorted()
                .toList();
    }

    private boolean sendCommand(AuditAction action, String machineId, Map<String, Object> details,
                                BooleanSupplier dispatch) {
        boolean sent = auditedMethodRunner.runWhenChanged(action, DEVICE, machineId, details, dispatch);
        if (!sent) {
            boolean everyMachine = machineId == null;
            auditRecorder.record(AuditEntry.builder()
                    .action(action)
                    .outcome(everyMachine ? AuditOutcome.FAILURE : AuditOutcome.REFUSED)
                    .reason(everyMachine ? NOT_AVAILABLE_FOR_EVERY_MACHINE : UNREACHABLE)
                    .targetType(DEVICE)
                    .targetId(machineId)
                    .details(details)
                    .build());
        }
        return sent;
    }
}
