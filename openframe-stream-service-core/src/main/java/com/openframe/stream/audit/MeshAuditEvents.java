package com.openframe.stream.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.audit.RemoteTunnelKind;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.redis.CachedMachineInfo;
import com.openframe.data.repository.redis.MachineIdCacheService;
import com.openframe.stream.mapping.SourceEventTypes.MeshCentral;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.*;
import static com.openframe.data.document.audit.AuditDetailKey.ANSWER;
import static com.openframe.data.document.audit.AuditDetailKey.BYTE_COUNT;
import static com.openframe.data.document.audit.AuditDetailKey.GUEST_NAME;
import static com.openframe.data.document.audit.AuditDetailKey.KIND;
import static com.openframe.data.document.audit.AuditDetailKey.MESSAGE;
import static com.openframe.data.document.audit.AuditDetailKey.MESSAGE_ARGS;
import static com.openframe.data.document.audit.AuditDetailKey.TOOL_MESSAGE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.TOOL_NODE_ID;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.document.audit.AuditTargetType.MESH_DEVICE_GROUP;
import static com.openframe.data.document.audit.AuditTargetType.TENANT;
import static com.openframe.data.document.audit.AuditTargetType.TOOL_ACCOUNT;
import static com.openframe.stream.audit.ToolRows.text;
import static org.apache.commons.lang3.ObjectUtils.firstNonNull;

@Slf4j
@Component
@RequiredArgsConstructor
public class MeshAuditEvents {

    private static final String MESHCENTRAL = "MeshCentral";
    private static final String MSG_ID = "msgid";
    private static final String MSG_ARGS = "msgArgs";
    private static final String USER_ID = "userid";
    private static final String USER_IDS = "userids";
    private static final String USER_NAME = "username";
    private static final String ACCOUNT = "account";
    private static final String DISPATCH_IDS = "ids";
    private static final String NODE_ID_PREFIX = "node/";
    private static final Set<String> IGNORED_TYPES = Set.of(MeshCentral.SERVER_STARTED, MeshCentral.SERVER_STOPPED,
            MeshCentral.NODE_DEVICE_SESSIONS, MeshCentral.NODE_SYSINFO_HASH, MeshCentral.NODE_SESSION_COMPRESSION,
            MeshCentral.NODE_DIAGNOSTIC, MeshCentral.NODE_DEVICE_SHARE_UPDATE, MeshCentral.NODE_AMT_ACTIVATE,
            MeshCentral.WS_SESSION_COUNT, MeshCentral.SERVER_TIMELINE_STATS, MeshCentral.SCAN_AMT_DEVICE,
            MeshCentral.USER_LOGOUT, MeshCentral.USER_UI_CUSTOM_EVENT, MeshCentral.USER_LOGIN_TOKEN_CHANGED,
            MeshCentral.TWO_FACTOR_RESPONSE);
    private static final Set<String> IGNORED_MESSAGES = Stream.of(
                    keysOf(MeshCentral.USER_ACCOUNTCHANGE, MeshCentral.ACCOUNT_LANGUAGE_CHANGED,
                            MeshCentral.DEVICE_GROUP_NOTIFICATIONS_CHANGED, MeshCentral.ACCOUNT_DISPLAY_NAME_CHANGED,
                            MeshCentral.ACCOUNT_DISPLAY_NAME_REMOVED, MeshCentral.ACCOUNT_NOTIFICATIONS_CHANGED),
                    keysOf(MeshCentral.NODE_AGENT_LOG, MeshCentral.SESSION_COMPRESSION_REPORTED,
                            MeshCentral.AMT_ACTIVATION_REQUESTED, MeshCentral.HELP_REQUESTED,
                            MeshCentral.AMT_TLS_ACTIVATION_REQUESTED, MeshCentral.OLD_AGENT_VERSION,
                            MeshCentral.OUTDATED_CERTIFICATE_CHECK, MeshCentral.INSECURE_TUNNELS,
                            MeshCentral.DEVICE_POWERED_ON))
            .flatMap(Collection::stream)
            .collect(Collectors.toUnmodifiableSet());
    private static final Set<String> COUNTED_DELETES = Set.copyOf(keysOf(MeshCentral.NODE_AGENT_LOG,
            MeshCentral.FOLDER_DELETED, MeshCentral.FILES_DELETED));
    private static final Set<String> USER_IS_TARGET = Stream.of(
                    keysOf(MeshCentral.USER_ACCOUNTCREATE, MeshCentral.ACCOUNT_CREATED_WITH_USERNAME,
                            MeshCentral.ACCOUNT_CREATED_WITH_EMAIL),
                    keysOf(MeshCentral.USER_ACCOUNTCHANGE, MeshCentral.ACCOUNT_DEVICE_RIGHTS_REMOVED),
                    keysOf(MeshCentral.USER_ACCOUNTREMOVE, MeshCentral.ACCOUNT_REMOVED))
            .flatMap(Collection::stream)
            .collect(Collectors.toUnmodifiableSet());
    private static final String USER_ID_IS_TARGET = keyOf(MeshCentral.MESH_CHANGE,
            MeshCentral.USER_REMOVED_FROM_DEVICE_GROUP);
    private static final String USER_NAME_IS_TARGET = keyOf(MeshCentral.MESH_CHANGE, null);
    private static final Set<String> REMOTE_DESKTOP_MESSAGES = Stream.of(
                    keysOf(MeshCentral.RELAY_LOG, MeshCentral.SHARED_DESKTOP_STARTED,
                            MeshCentral.SHARED_DESKTOP_JOINED, MeshCentral.SHARED_DESKTOP_LEFT,
                            MeshCentral.DESKTOP_SESSION_STARTED, MeshCentral.DESKTOP_SESSION_ENDED),
                    keysOf(MeshCentral.NODE_AGENT_LOG, MeshCentral.AGENT_LOG_CLIPBOARD_GET,
                            MeshCentral.AGENT_LOG_CLIPBOARD_SET, MeshCentral.DESKTOP_INPUT_LOCKED,
                            MeshCentral.DESKTOP_CONNECTION_BAR_SHOWN, MeshCentral.DESKTOP_CONNECTION_BAR_FAILED,
                            MeshCentral.DESKTOP_STARTED_WITH_TOAST, MeshCentral.DESKTOP_STARTED_WITHOUT_NOTICE))
            .flatMap(Collection::stream)
            .collect(Collectors.toUnmodifiableSet());
    private static final Set<AuditAction> CLIPBOARD_ACTIONS = Set.of(REMOTE_CLIPBOARD_VIEW, REMOTE_CLIPBOARD_SET);
    private static final Set<AuditAction> NAMED_BY_FIRST_ARGUMENT = Set.of(MESH_DEVICE_ADD, MESH_DEVICE_DELETE,
            MESH_DEVICE_MOVE);
    private static final Map<Integer, String> CONSENT_ANSWERS = Map.ofEntries(
            Map.entry(MeshCentral.TERMINAL_ACCEPTED, "accepted"),
            Map.entry(MeshCentral.DESKTOP_ACCEPTED, "accepted"),
            Map.entry(MeshCentral.FILES_ACCEPTED, "accepted"),
            Map.entry(MeshCentral.TERMINAL_REJECTED, "rejected"),
            Map.entry(MeshCentral.DESKTOP_REJECTED, "rejected"),
            Map.entry(MeshCentral.FILES_REJECTED, "rejected"),
            Map.entry(MeshCentral.DESKTOP_CLOSED_BY_DEVICE_USER, "closed_by_end_user"));
    private static final Map<Integer, RemoteTunnelKind> TUNNEL_KINDS = Map.ofEntries(
            Map.entry(MeshCentral.RELAY_SESSION_STARTED, RemoteTunnelKind.RELAY),
            Map.entry(MeshCentral.RELAY_SESSION_ENDED, RemoteTunnelKind.RELAY),
            Map.entry(MeshCentral.TERMINAL_SESSION_STARTED, RemoteTunnelKind.TERMINAL),
            Map.entry(MeshCentral.TERMINAL_SESSION_ENDED, RemoteTunnelKind.TERMINAL),
            Map.entry(MeshCentral.DESKTOP_SESSION_STARTED, RemoteTunnelKind.DESKTOP),
            Map.entry(MeshCentral.DESKTOP_SESSION_ENDED, RemoteTunnelKind.DESKTOP),
            Map.entry(MeshCentral.FILES_SESSION_STARTED, RemoteTunnelKind.FILES),
            Map.entry(MeshCentral.FILES_SESSION_ENDED, RemoteTunnelKind.FILES),
            Map.entry(MeshCentral.LOCAL_RELAY_SESSION_STARTED, RemoteTunnelKind.LOCAL_RELAY),
            Map.entry(MeshCentral.LOCAL_RELAY_SESSION_ENDED, RemoteTunnelKind.LOCAL_RELAY),
            Map.entry(MeshCentral.WEB_SSH_SESSION_STARTED, RemoteTunnelKind.WEB_SSH),
            Map.entry(MeshCentral.WEB_SSH_SESSION_ENDED, RemoteTunnelKind.WEB_SSH),
            Map.entry(MeshCentral.WEB_SFTP_SESSION_STARTED, RemoteTunnelKind.WEB_SFTP),
            Map.entry(MeshCentral.WEB_SFTP_SESSION_ENDED, RemoteTunnelKind.WEB_SFTP),
            Map.entry(MeshCentral.WEB_RDP_SESSION_STARTED, RemoteTunnelKind.WEB_RDP),
            Map.entry(MeshCentral.WEB_RDP_SESSION_ENDED, RemoteTunnelKind.WEB_RDP),
            Map.entry(MeshCentral.WEB_VNC_SESSION_STARTED, RemoteTunnelKind.WEB_VNC),
            Map.entry(MeshCentral.WEB_VNC_SESSION_ENDED, RemoteTunnelKind.WEB_VNC),
            Map.entry(MeshCentral.MESSENGER_SESSION_STARTED, RemoteTunnelKind.MESSENGER),
            Map.entry(MeshCentral.MESSENGER_SESSION_ENDED, RemoteTunnelKind.MESSENGER));
    private static final Map<Integer, String> LOGIN_FAILURES = Map.ofEntries(
            Map.entry(MeshCentral.LOGIN_WRONG_SECOND_FACTOR, "WRONG_SECOND_FACTOR"),
            Map.entry(MeshCentral.LOGIN_ACCOUNT_LOCKED, "ACCOUNT_LOCKED"),
            Map.entry(MeshCentral.LOGIN_INVALID, "INVALID_CREDENTIALS"),
            Map.entry(MeshCentral.LOGIN_DENIED, "LOGIN_DENIED"));
    private static final Map<String, AuditAction> ACTIONS = actions();

    private final ObjectMapper objectMapper;
    private final ObjectProvider<RemoteSessionLookup> remoteSessionLookup;
    private final MachineIdCacheService machineIdCacheService;

    private record MeshRow(DeserializedDebeziumMessage message, String tenantId, String nodeId, String machineId,
                           AuditAction action, Integer msgId, JsonNode row) {

        String type() {
            return message.getSourceEventType();
        }

        String firstArgument() {
            return text(row.path(MSG_ARGS).path(0));
        }
    }

    public List<ToolAuditEvent> eventsOf(DeserializedDebeziumMessage message, IntegratedToolEnrichedData enriched) {
        JsonNode row = ToolRows.parse(objectMapper, message.getDebeziumMessage());
        String type = message.getSourceEventType();
        JsonNode msgIdNode = row.path(MSG_ID);
        Integer msgId = msgIdNode.isIntegralNumber() ? msgIdNode.intValue() : null;
        if (isIgnored(type, msgId, row)) {
            return List.of();
        }
        AuditAction action = actionOf(type, msgId);
        String nodeId = nodeIdOf(message, action, row);
        String machineId = machineIdOf(message, enriched, nodeId);
        MeshRow meshRow = new MeshRow(message, enriched.getTenantId(), nodeId, machineId, action, msgId, row);
        return eventOf(meshRow).stream().toList();
    }

    private static String nodeIdOf(DeserializedDebeziumMessage message, AuditAction action, JsonNode row) {
        if (message.getAgentId() != null || action != MESH_DEVICE_ADD) {
            return message.getAgentId();
        }
        return row.path(DISPATCH_IDS).valueStream()
                .map(JsonNode::asString)
                .filter(id -> id.startsWith(NODE_ID_PREFIX))
                .findFirst()
                .orElse(null);
    }

    private String machineIdOf(DeserializedDebeziumMessage message, IntegratedToolEnrichedData enriched,
            String nodeId) {
        if (StringUtils.hasText(enriched.getMachineId())) {
            return enriched.getMachineId();
        }
        if (message.getAgentId() != null || nodeId == null) {
            return null;
        }
        CachedMachineInfo machine = machineIdCacheService.getMachine(enriched.getTenantId(), ToolType.MESHCENTRAL,
                nodeId);
        return machine == null ? null : machine.getMachineId();
    }

    private static boolean isIgnored(String type, Integer msgId, JsonNode row) {
        return IGNORED_TYPES.contains(type) || IGNORED_MESSAGES.contains(keyOf(type, msgId))
                || MeshCentral.NODE_CHANGE.equals(type) && text(row, USER_ID) == null;
    }

    private static AuditAction actionOf(String type, Integer msgId) {
        AuditAction action = firstNonNull(ACTIONS.get(keyOf(type, msgId)), ACTIONS.get(anyMessageKeyOf(type)));
        if (action != null) {
            return action;
        }
        log.error("MeshCentral event {} with message id {} has no audit action, recorded as {}", type, msgId,
                MESH_EVENT_OTHER.getName());
        return MESH_EVENT_OTHER;
    }

    private Optional<ToolAuditEvent> eventOf(MeshRow row) {
        Optional<RemoteSessionAuditIds> sessionOfRelay = sessionByRelayOf(row);
        Optional<RemoteSessionAuditIds> session = sessionOfRelay.or(() -> sessionByTimeOf(row));
        if (row.action() == REMOTE_RECORDING_CREATE && session.isPresent()) {
            return Optional.empty();
        }
        AuditTargetType targetType = targetTypeOf(row);
        Map<String, Object> details = detailsOf(row);
        AuditEntry.AuditEntryBuilder entry = AuditEntry.builder()
                .id(row.message().getToolEventId())
                .occurredAt(ToolRows.toolTime(row.message()))
                .action(row.action())
                .outcome(SUCCESS)
                .tenantId(row.tenantId())
                .originTool(AuditOriginTool.MESHCENTRAL)
                .deviceId(row.machineId())
                .remoteSessionId(session.map(RemoteSessionAuditIds::id).orElse(null))
                .targetType(targetType)
                .details(details);
        withTarget(entry, details, row, targetType);
        withOutcome(entry, row);
        AuditActor actor = session.filter(_ -> isDoneInRemoteDesktop(row))
                .map(RemoteSessionAuditIds::technicianId)
                .map(AuditActor::user)
                .orElseGet(() -> actorOf(row));
        ToolAuditEvent event = sessionOfRelay
                .map(parent -> new ToolAuditEvent(entry.build(), actor, parent.startEventId(),
                        parent.startRootEventId()))
                .orElseGet(() -> new ToolAuditEvent(entry.build(), actor));
        return Optional.of(event);
    }

    private Optional<RemoteSessionAuditIds> sessionByRelayOf(MeshRow row) {
        String relayId = row.firstArgument();
        if (row.action() != MESH_SHARED_DESKTOP_CHANGE || row.machineId() == null || relayId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(remoteSessionLookup.getIfAvailable())
                .flatMap(lookup -> lookup.findByRelayId(row.tenantId(), row.machineId(), relayId));
    }

    private Optional<RemoteSessionAuditIds> sessionByTimeOf(MeshRow row) {
        if (row.machineId() == null) {
            return Optional.empty();
        }
        Instant toolTime = ToolRows.toolTime(row.message());
        return Optional.ofNullable(remoteSessionLookup.getIfAvailable())
                .flatMap(lookup -> lookup.findByMachineIdAndTime(row.tenantId(), row.machineId(), toolTime));
    }

    private static AuditTargetType targetTypeOf(MeshRow row) {
        if (row.action() == REMOTE_RECORDING_CREATE) {
            return DEVICE;
        }
        if (row.action() == MESH_ACCESS_CHANGE) {
            return accessTargetTypeOf(row.type());
        }
        AuditTargetType targetType = row.action().getTargetType();
        if (targetType != null) {
            return targetType;
        }
        return row.nodeId() != null ? DEVICE : TENANT;
    }

    private static AuditTargetType accessTargetTypeOf(String type) {
        if (type.startsWith("node.")) {
            return DEVICE;
        }
        if (type.startsWith("user.")) {
            return TOOL_ACCOUNT;
        }
        return type.startsWith("mesh.") ? MESH_DEVICE_GROUP : TENANT;
    }

    private static void withTarget(AuditEntry.AuditEntryBuilder entry, Map<String, Object> details, MeshRow row,
                                   AuditTargetType targetType) {
        JsonNode raw = row.row();
        switch (targetType) {
            case DEVICE -> withDevice(entry, details, row);
            case TOOL_ACCOUNT -> entry.targetId(firstNonNull(text(raw.path(ACCOUNT), "_id"), text(raw, USER_ID)))
                    .targetName(firstNonNull(text(raw.path(ACCOUNT), "name"), text(raw, USER_NAME)));
            case MESH_DEVICE_GROUP -> entry.targetId(text(raw, "meshid"))
                    .targetName(firstNonNull(text(raw, "name"), row.firstArgument()));
            case TENANT -> entry.targetId(row.tenantId());
        }
    }

    private static void withDevice(AuditEntry.AuditEntryBuilder entry, Map<String, Object> details, MeshRow row) {
        entry.targetId(row.machineId());
        if (NAMED_BY_FIRST_ARGUMENT.contains(row.action())) {
            entry.targetName(row.firstArgument());
        }
        if (row.machineId() == null) {
            details.put(TOOL_NODE_ID.getKey(), row.nodeId());
        }
    }

    private static void withOutcome(AuditEntry.AuditEntryBuilder entry, MeshRow row) {
        if (row.action() == MESH_LOGIN_FAIL) {
            entry.outcome(REFUSED).reason(LOGIN_FAILURES.get(row.msgId()));
            return;
        }
        boolean nothingDeleted = COUNTED_DELETES.contains(keyOf(row.type(), row.msgId()))
                && row.row().path(MSG_ARGS).path(1).asInt(-1) == 0;
        if (nothingDeleted) {
            entry.outcome(FAILURE);
        }
    }

    private static boolean isDoneInRemoteDesktop(MeshRow row) {
        return REMOTE_DESKTOP_MESSAGES.contains(keyOf(row.type(), row.msgId())) && text(row.row(), USER_ID) != null;
    }

    private static boolean isAnsweredByDeviceUser(MeshRow row) {
        return row.action() == MESH_CONSENT_CHANGE && CONSENT_ANSWERS.containsKey(row.msgId());
    }

    private static AuditActor actorOf(MeshRow row) {
        String key = keyOf(row.type(), row.msgId());
        if (USER_IS_TARGET.contains(key)) {
            return AuditActor.system(MESHCENTRAL);
        }
        if (isAnsweredByDeviceUser(row)) {
            return row.machineId() == null
                    ? AuditActor.system(MESHCENTRAL)
                    : AuditActor.endUser(row.machineId(), List.of(), row.tenantId());
        }
        JsonNode raw = row.row();
        String userId = USER_ID_IS_TARGET.equals(key)
                ? null
                : firstNonNull(text(raw, USER_ID), text(raw.path(USER_IDS).path(0)));
        String userName = USER_NAME_IS_TARGET.equals(key) ? null : text(raw, USER_NAME);
        if (userId != null || userName != null) {
            return AuditActor.toolAccount(userId, userName, null);
        }
        String guestName = text(raw, "guestname");
        return guestName == null ? AuditActor.system(MESHCENTRAL) : AuditActor.toolAccount(null, guestName, null);
    }

    private static Map<String, Object> detailsOf(MeshRow row) {
        JsonNode raw = row.row();
        Map<String, Object> details = ToolRows.baseDetails(row.message());
        details.put(TOOL_MESSAGE_ID.getKey(), row.msgId());
        details.put(GUEST_NAME.getKey(), text(raw, "guestname"));
        if (CLIPBOARD_ACTIONS.contains(row.action())) {
            details.put(BYTE_COUNT.getKey(), ToolRows.plain(raw.path(MSG_ARGS).path(0)));
            return details;
        }
        details.put(MESSAGE.getKey(), text(raw, "msg"));
        details.put(MESSAGE_ARGS.getKey(), ToolRows.plain(raw.path(MSG_ARGS)));
        switch (row.action()) {
            case MESH_DEVICE_COMMAND_RUN -> List.of("cmds", "cmdType", "runAsUser")
                    .forEach(field -> details.put(field, ToolRows.plain(raw.path(field))));
            case MESH_CONSENT_CHANGE -> details.put(ANSWER.getKey(), CONSENT_ANSWERS.get(row.msgId()));
            case REMOTE_TUNNEL_START, REMOTE_TUNNEL_END -> details.put(KIND.getKey(), tunnelKindOf(row).getValue());
        }
        return details;
    }

    private static RemoteTunnelKind tunnelKindOf(MeshRow row) {
        return row.msgId() == null ? RemoteTunnelKind.FILES : TUNNEL_KINDS.get(row.msgId());
    }

    private static String keyOf(String type, Integer msgId) {
        return type + ":" + msgId;
    }

    private static List<String> keysOf(String type, Integer... msgIds) {
        return Arrays.stream(msgIds).map(msgId -> keyOf(type, msgId)).toList();
    }

    private static String anyMessageKeyOf(String type) {
        return type + ":*";
    }

    private static Map<String, AuditAction> actions() {
        Map<String, AuditAction> actions = new HashMap<>();
        put(actions, MESH_SHARED_DESKTOP_CHANGE, MeshCentral.RELAY_LOG, MeshCentral.SHARED_DESKTOP_JOINED,
                MeshCentral.SHARED_DESKTOP_LEFT, MeshCentral.SHARED_DESKTOP_STARTED,
                MeshCentral.SHARED_DESKTOP_CLOSED);
        put(actions, REMOTE_TUNNEL_START, MeshCentral.RELAY_LOG, MeshCentral.RELAY_SESSION_STARTED,
                MeshCentral.TERMINAL_SESSION_STARTED, MeshCentral.DESKTOP_SESSION_STARTED,
                MeshCentral.FILES_SESSION_STARTED, MeshCentral.LOCAL_RELAY_SESSION_STARTED,
                MeshCentral.WEB_SSH_SESSION_STARTED, MeshCentral.WEB_SFTP_SESSION_STARTED,
                MeshCentral.WEB_RDP_SESSION_STARTED, MeshCentral.WEB_VNC_SESSION_STARTED,
                MeshCentral.MESSENGER_SESSION_STARTED, null);
        put(actions, REMOTE_TUNNEL_END, MeshCentral.RELAY_LOG, MeshCentral.RELAY_SESSION_ENDED,
                MeshCentral.TERMINAL_SESSION_ENDED, MeshCentral.DESKTOP_SESSION_ENDED, MeshCentral.FILES_SESSION_ENDED,
                MeshCentral.MESSENGER_SESSION_ENDED, MeshCentral.LOCAL_RELAY_SESSION_ENDED,
                MeshCentral.WEB_SSH_SESSION_ENDED, MeshCentral.WEB_SFTP_SESSION_ENDED,
                MeshCentral.WEB_RDP_SESSION_ENDED, MeshCentral.WEB_VNC_SESSION_ENDED);
        put(actions, MESH_FILE_CHANGE, MeshCentral.NODE_AGENT_LOG, MeshCentral.FOLDER_CREATED, MeshCentral.FILE_DELETED,
                MeshCentral.FOLDER_DELETED, MeshCentral.FILES_DELETED, MeshCentral.FILE_RENAMED,
                MeshCentral.FILE_UPLOADED, MeshCentral.FILE_COPIED, MeshCentral.FILE_MOVED,
                MeshCentral.FILE_UPLOADED_WITH_SIZE, MeshCentral.FILE_CREATED);
        put(actions, MESH_FILE_CHANGE, MeshCentral.NODE_BATCH_UPLOAD, MeshCentral.FILES_BATCH_UPLOADED);
        put(actions, MESH_FILE_DOWNLOAD, MeshCentral.NODE_AGENT_LOG, MeshCentral.FILE_DOWNLOADED,
                MeshCentral.CORE_DUMP_DOWNLOADED, MeshCentral.FILE_DOWNLOADED_WITH_SIZE);
        put(actions, MESH_DEVICE_COMMAND_RUN, MeshCentral.NODE_RUN_COMMANDS, MeshCentral.COMMANDS_RUN,
                MeshCentral.COMMANDS_RUN_AS_USER, MeshCentral.COMMANDS_RUN_AS_USER_IF_POSSIBLE);
        put(actions, MESH_DEVICE_COMMAND_RUN, MeshCentral.NODE_AGENT_LOG, MeshCentral.CONSOLE_COMMAND_RUN,
                MeshCentral.MESSAGE_BOX_SHOWN, MeshCentral.PROCESS_KILLED, MeshCentral.ADDRESS_OPENED,
                MeshCentral.AMT_ACTIVATION_STARTED, MeshCentral.TOAST_SHOWN, MeshCentral.ALERT_BOX_SHOWN);
        put(actions, MESH_INPUT_LOCK_TOGGLE, MeshCentral.NODE_AGENT_LOG, MeshCentral.DESKTOP_INPUT_LOCKED);
        put(actions, MESH_CONSENT_CHANGE, MeshCentral.NODE_AGENT_LOG, MeshCentral.TERMINAL_ACCEPTED,
                MeshCentral.TERMINAL_REJECTED, MeshCentral.DESKTOP_CLOSED_BY_DEVICE_USER, MeshCentral.DESKTOP_ACCEPTED,
                MeshCentral.DESKTOP_CONNECTION_BAR_SHOWN, MeshCentral.DESKTOP_CONNECTION_BAR_FAILED,
                MeshCentral.DESKTOP_REJECTED, MeshCentral.DESKTOP_STARTED_WITH_TOAST,
                MeshCentral.DESKTOP_STARTED_WITHOUT_NOTICE, MeshCentral.FILES_ACCEPTED, MeshCentral.FILES_REJECTED,
                MeshCentral.FILES_STARTED_WITH_TOAST, MeshCentral.FILES_STARTED_WITHOUT_NOTICE);
        put(actions, MESH_USER_SESSION_END, MeshCentral.USER_END_SESSION, MeshCentral.DESKTOP_SESSION_DISCONNECTED);
        put(actions, MESH_USER_SESSION_END, MeshCentral.NODE_AGENT_LOG, MeshCentral.DESKTOP_SESSION_DISCONNECTED,
                MeshCentral.TERMINAL_SESSION_DISCONNECTED, MeshCentral.FILES_SESSION_DISCONNECTED,
                MeshCentral.ROUTING_SESSION_DISCONNECTED);
        put(actions, MESH_DEVICE_DELETE, MeshCentral.NODE_REMOVE, MeshCentral.DEVICE_REMOVED, null);
        put(actions, REMOTE_POWER_CHANGE, MeshCentral.NODE_AGENT_LOG, MeshCentral.POWER_ACTION_RUN);
        put(actions, REMOTE_POWER_CHANGE, MeshCentral.NODE_TURN_ON, MeshCentral.DEVICE_TURNED_ON);
        put(actions, REMOTE_POWER_CHANGE, MeshCentral.NODE_TURN_OFF, MeshCentral.DEVICE_TURNED_OFF);
        put(actions, REMOTE_CLIPBOARD_VIEW, MeshCentral.NODE_AGENT_LOG, MeshCentral.AGENT_LOG_CLIPBOARD_GET);
        put(actions, REMOTE_CLIPBOARD_SET, MeshCentral.NODE_AGENT_LOG, MeshCentral.AGENT_LOG_CLIPBOARD_SET);
        put(actions, REMOTE_RECORDING_CREATE, MeshCentral.RELAY_RECORDING, MeshCentral.RECORDING_FINISHED, null);
        put(actions, MESH_DEVICE_SHARE_CREATE, MeshCentral.NODE_DEVICE_SHARE_ADD, MeshCentral.DEVICE_SHARE_ADDED,
                MeshCentral.DEVICE_SHARE_ADDED_UNLIMITED, MeshCentral.DEVICE_SHARE_ADDED_DAILY,
                MeshCentral.DEVICE_SHARE_ADDED_WEEKLY);
        put(actions, MESH_DEVICE_SHARE_DELETE, MeshCentral.NODE_DEVICE_SHARE_REMOVE, MeshCentral.DEVICE_SHARE_REMOVED);
        put(actions, MESH_ACCOUNT_CREATE, MeshCentral.USER_ACCOUNTCREATE, MeshCentral.ACCOUNT_CREATED_WITH_USERNAME,
                MeshCentral.ACCOUNT_CREATED_WITH_EMAIL, MeshCentral.ACCOUNT_CREATED_WITH_NAME, null);
        put(actions, MESH_ACCOUNT_UPDATE, MeshCentral.USER_ACCOUNTCHANGE, MeshCentral.ACCOUNT_CHANGED,
                MeshCentral.ACCOUNT_PASSWORD_CHANGED, MeshCentral.ACCOUNT_CREDENTIALS_CHANGED,
                MeshCentral.EMAIL_2FA_ENABLED, MeshCentral.EMAIL_2FA_DISABLED, MeshCentral.AUTHENTICATOR_APP_ADDED,
                MeshCentral.AUTHENTICATOR_APP_REMOVED, MeshCentral.BACKUP_CODES_GENERATED,
                MeshCentral.BACKUP_CODES_CLEARED, MeshCentral.SECURITY_KEY_REMOVED, MeshCentral.SECURITY_KEY_ADDED,
                MeshCentral.PHONE_NUMBER_VERIFIED, MeshCentral.PHONE_NUMBER_REMOVED, MeshCentral.PUSH_AUTH_DEVICE_ADDED,
                MeshCentral.PUSH_AUTH_DEVICE_REMOVED, MeshCentral.ACCOUNT_LDAP_SYNC_ENABLED,
                MeshCentral.MESSAGING_ACCOUNT_VERIFIED, MeshCentral.MESSAGING_ACCOUNT_REMOVED,
                MeshCentral.DUO_2FA_ENABLED, MeshCentral.DUO_2FA_DISABLED, null);
        put(actions, MESH_ACCOUNT_UPDATE, MeshCentral.USER_PASSCHANGE, (Integer) null);
        put(actions, MESH_ACCOUNT_UPDATE, MeshCentral.USER_LOGIN_TOKEN_ADDED, MeshCentral.LOGIN_TOKEN_ADDED);
        put(actions, MESH_ACCOUNT_DELETE, MeshCentral.USER_ACCOUNTREMOVE, MeshCentral.ACCOUNT_REMOVED, null);
        put(actions, MESH_ACCESS_CHANGE, MeshCentral.NODE_CHANGE, MeshCentral.DEVICE_RIGHTS_REMOVED,
                MeshCentral.DEVICE_RIGHTS_CHANGED, MeshCentral.USER_DEVICE_RIGHTS_REMOVED,
                MeshCentral.USER_DEVICE_RIGHTS_CHANGED);
        put(actions, MESH_ACCESS_CHANGE, MeshCentral.USER_ACCOUNTCHANGE, MeshCentral.USER_GROUP_MEMBERSHIP_CHANGED,
                MeshCentral.DEVICE_GROUP_MEMBERSHIP_CHANGED, MeshCentral.USER_DEVICE_RIGHTS_REMOVED,
                MeshCentral.USER_DEVICE_RIGHTS_CHANGED, MeshCentral.ACCOUNT_DEVICE_RIGHTS_REMOVED);
        put(actions, MESH_ACCESS_CHANGE, MeshCentral.MESH_CHANGE, MeshCentral.USER_GROUP_ADDED_TO_DEVICE_GROUP,
                MeshCentral.USER_GROUP_REMOVED_FROM_DEVICE_GROUP, MeshCentral.USER_REMOVED_FROM_USER_GROUP,
                MeshCentral.USER_REMOVED_FROM_DEVICE_GROUP, null);
        actions.put(anyMessageKeyOf(MeshCentral.UGRP_CREATE_USERGROUP), MESH_ACCESS_CHANGE);
        actions.put(anyMessageKeyOf(MeshCentral.UGRP_DELETE_USERGROUP), MESH_ACCESS_CHANGE);
        actions.put(anyMessageKeyOf(MeshCentral.UGRP_USERGROUP_CHANGE), MESH_ACCESS_CHANGE);
        put(actions, MESH_LOGIN, MeshCentral.USER_LOGIN, MeshCentral.LOGIN);
        put(actions, MESH_LOGIN_FAIL, MeshCentral.AUTH_FAIL, MeshCentral.LOGIN_WRONG_SECOND_FACTOR,
                MeshCentral.LOGIN_ACCOUNT_LOCKED, MeshCentral.LOGIN_INVALID, MeshCentral.LOGIN_DENIED);
        put(actions, MESH_DEVICE_GROUP_CREATE, MeshCentral.MESH_CREATE, MeshCentral.DEVICE_GROUP_CREATED_BY_AGENT,
                MeshCentral.DEVICE_GROUP_UNDELETED, MeshCentral.DEVICE_GROUP_CREATED, null);
        put(actions, MESH_DEVICE_GROUP_UPDATE, MeshCentral.MESH_CHANGE, MeshCentral.AMT_POLICY_CHANGED,
                MeshCentral.DEVICE_GROUP_CHANGED);
        put(actions, MESH_DEVICE_GROUP_DELETE, MeshCentral.MESH_DELETE, MeshCentral.DEVICE_GROUP_DELETED);
        put(actions, MESH_DEVICE_ADD, MeshCentral.NODE_ADD, MeshCentral.DEVICE_ADDED_BY_AGENT,
                MeshCentral.DEVICE_ADDED, null);
        put(actions, MESH_DEVICE_MOVE, MeshCentral.NODE_MESH_CHANGE, MeshCentral.DEVICE_MOVED);
        put(actions, MESH_DEVICE_UPDATE, MeshCentral.NODE_CHANGE, MeshCentral.DEVICE_CHANGED,
                MeshCentral.DEVICE_RELAY_REMOVED, MeshCentral.DEVICE_RELAY_SET, null);
        return Map.copyOf(actions);
    }

    private static void put(Map<String, AuditAction> actions, AuditAction action, String type, Integer... msgIds) {
        keysOf(type, msgIds).forEach(key -> actions.put(key, action));
    }
}
