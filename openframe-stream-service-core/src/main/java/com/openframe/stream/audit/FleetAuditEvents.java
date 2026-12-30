package com.openframe.stream.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.redis.CachedMachineInfo;
import com.openframe.data.repository.redis.MachineIdCacheService;
import com.openframe.stream.mapping.SourceEventTypes.Fleet;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static com.openframe.data.document.audit.AuditAction.*;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.document.audit.AuditTargetType.TENANT;
import static com.openframe.stream.audit.ToolRows.text;
import static org.apache.commons.lang3.ObjectUtils.firstNonNull;

@Slf4j
@Component
@RequiredArgsConstructor
public class FleetAuditEvents {

    private static final String FLEET = "Fleet";
    private static final String USER_ID = "user_id";
    private static final String USER_NAME = "user_name";
    private static final String USER_EMAIL = "user_email";
    private static final String EMAIL = "email";
    private static final String HOST_ID = "host_id";
    private static final String HOST_IDS = "host_ids";
    private static final String HOST_DISPLAY_NAME = "host_display_name";
    private static final String HOST_DISPLAY_NAMES = "host_display_names";
    private static final String QUERY_IDS = "query_ids";
    private static final String FAILED_PREFIX = "failed";
    private static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    private static final List<String> SETTING_TYPES = List.of(Fleet.EDITED_AGENT_OPTIONS, Fleet.EDITED_ENROLL_SECRETS,
            Fleet.ENABLED_MACOS_DISK_ENCRYPTION, Fleet.DISABLED_MACOS_DISK_ENCRYPTION, Fleet.EDITED_MACOS_MIN_VERSION,
            Fleet.EDITED_IOS_MIN_VERSION, Fleet.EDITED_IPADOS_MIN_VERSION, Fleet.EDITED_WINDOWS_UPDATES,
            Fleet.ENABLED_MACOS_UPDATE_NEW_HOSTS, Fleet.DISABLED_MACOS_UPDATE_NEW_HOSTS,
            Fleet.ENABLED_MACOS_SETUP_END_USER_AUTH, Fleet.DISABLED_MACOS_SETUP_END_USER_AUTH,
            Fleet.CHANGED_MACOS_SETUP_ASSISTANT, Fleet.DELETED_MACOS_SETUP_ASSISTANT, Fleet.ADDED_BOOTSTRAP_PACKAGE,
            Fleet.DELETED_BOOTSTRAP_PACKAGE, Fleet.ENABLED_MANAGED_LOCAL_ACCOUNT, Fleet.DISABLED_MANAGED_LOCAL_ACCOUNT,
            Fleet.ENABLED_RECOVERY_LOCK_PASSWORDS, Fleet.DISABLED_RECOVERY_LOCK_PASSWORDS,
            Fleet.ENABLED_CONDITIONAL_ACCESS_AUTOMATIONS, Fleet.DISABLED_CONDITIONAL_ACCESS_AUTOMATIONS,
            Fleet.UPDATE_CONDITIONAL_ACCESS_BYPASS, Fleet.ADDED_CONDITIONAL_ACCESS_INTEGRATION_MICROSOFT,
            Fleet.DELETED_CONDITIONAL_ACCESS_INTEGRATION_MICROSOFT, Fleet.ADDED_CONDITIONAL_ACCESS_OKTA,
            Fleet.DELETED_CONDITIONAL_ACCESS_OKTA, Fleet.ADDED_MICROSOFT_ENTRA_TENANT,
            Fleet.DELETED_MICROSOFT_ENTRA_TENANT, Fleet.ADDED_MICROSOFT_ENTRA_CLIENT_ID,
            Fleet.DELETED_MICROSOFT_ENTRA_CLIENT_ID, Fleet.ADDED_CERTIFICATE, Fleet.DELETED_CERTIFICATE,
            Fleet.EDITED_ANDROID_CERTIFICATE, Fleet.ADDED_SELF_SERVICE_CATEGORY, Fleet.EDITED_SELF_SERVICE_CATEGORY,
            Fleet.DELETED_SELF_SERVICE_CATEGORY, Fleet.ENABLED_WINDOWS_MDM, Fleet.DISABLED_WINDOWS_MDM,
            Fleet.ENABLED_WINDOWS_MDM_MIGRATION, Fleet.DISABLED_WINDOWS_MDM_MIGRATION, Fleet.ENABLED_ANDROID_MDM,
            Fleet.DISABLED_ANDROID_MDM, Fleet.ENABLED_GITOPS_MODE, Fleet.DISABLED_GITOPS_MODE,
            Fleet.ENABLED_GITOPS_EXCEPTION, Fleet.DISABLED_GITOPS_EXCEPTION, Fleet.ENABLED_ACTIVITY_AUTOMATIONS,
            Fleet.EDITED_ACTIVITY_AUTOMATIONS, Fleet.DISABLED_ACTIVITY_AUTOMATIONS, Fleet.ENABLED_HISTORICAL_DATASET,
            Fleet.DISABLED_HISTORICAL_DATASET, Fleet.CHANGED_ORG_LOGO, Fleet.DELETED_ORG_LOGO, Fleet.CREATED_PACK,
            Fleet.EDITED_PACK, Fleet.DELETED_PACK, Fleet.APPLIED_SPEC_PACK, Fleet.CREATED_TEAM, Fleet.DELETED_TEAM,
            Fleet.APPLIED_SPEC_TEAM, Fleet.ADDED_DIGICERT, Fleet.EDITED_DIGICERT, Fleet.DELETED_DIGICERT,
            Fleet.ADDED_NDES_SCEP_PROXY, Fleet.EDITED_NDES_SCEP_PROXY, Fleet.DELETED_NDES_SCEP_PROXY,
            Fleet.ADDED_CUSTOM_SCEP_PROXY, Fleet.EDITED_CUSTOM_SCEP_PROXY, Fleet.DELETED_CUSTOM_SCEP_PROXY,
            Fleet.ADDED_CUSTOM_EST_PROXY, Fleet.EDITED_CUSTOM_EST_PROXY, Fleet.DELETED_CUSTOM_EST_PROXY,
            Fleet.ADDED_HYDRANT, Fleet.EDITED_HYDRANT, Fleet.DELETED_HYDRANT, Fleet.ADDED_SMALLSTEP,
            Fleet.EDITED_SMALLSTEP, Fleet.DELETED_SMALLSTEP, Fleet.CREATED_CUSTOM_VARIABLE,
            Fleet.DELETED_CUSTOM_VARIABLE, Fleet.ENABLED_VPP, Fleet.DISABLED_VPP,
            Fleet.EDITED_SETUP_EXPERIENCE_SOFTWARE);
    private static final Map<String, AuditAction> ACTIONS = actions();

    private final ObjectMapper objectMapper;
    private final MachineIdCacheService machineIdCacheService;
    @Value("${openframe.fleet.openframe-account-email}")
    private final String openFrameAccountEmail;

    private record FleetRow(DeserializedDebeziumMessage message, String tenantId, AuditAction action, JsonNode row,
                            JsonNode details) {

        String type() {
            return message.getSourceEventType();
        }
    }

    public List<ToolAuditEvent> eventsOf(DeserializedDebeziumMessage message, IntegratedToolEnrichedData enriched) {
        JsonNode row = ToolRows.parse(objectMapper, message.getDebeziumMessage());
        if (openFrameAccountEmail.equals(text(row, USER_EMAIL))) {
            log.debug("Fleet activity {} {} was made through OpenFrame's own account, OpenFrame audits it itself",
                    message.getSourceEventType(), message.getToolEventId());
            return List.of();
        }
        AuditAction action = actionOf(message.getSourceEventType());
        FleetRow fleetRow = new FleetRow(message, enriched.getTenantId(), action, row, fleetDetailsOf(row));
        return switch (fleetRow.type()) {
            case Fleet.APPLIED_SPEC_POLICY -> specEvents(fleetRow, "policies");
            case Fleet.APPLIED_SPEC_SAVED_QUERY -> specEvents(fleetRow, "specs");
            case Fleet.DELETED_MULTIPLE_SAVED_QUERY -> deletedQueryEvents(fleetRow);
            case Fleet.TRANSFERRED_HOSTS -> transferEvents(fleetRow);
            default -> List.of(eventOf(fleetRow, enriched.getMachineId()));
        };
    }

    private static AuditAction actionOf(String type) {
        AuditAction action = ACTIONS.get(type);
        if (action != null) {
            return action;
        }
        log.error("Fleet activity type {} has no audit action, recorded as {}", type, FLEET_ACTIVITY_OTHER.getName());
        return FLEET_ACTIVITY_OTHER;
    }

    private JsonNode fleetDetailsOf(JsonNode row) {
        String json = text(row, "details");
        return json == null ? objectMapper.createObjectNode() : ToolRows.parse(objectMapper, json);
    }

    private ToolAuditEvent eventOf(FleetRow row, String enrichedMachineId) {
        String hostId = text(row.details(), HOST_ID);
        String machineId = StringUtils.hasText(enrichedMachineId)
                ? enrichedMachineId
                : machineIdOf(row.tenantId(), hostId);
        AuditTargetType targetType = targetTypeOf(row, machineId != null || hostId != null);
        Map<String, Object> details = detailsOf(row, row.details());
        AuditEntry.AuditEntryBuilder entry = entryOf(row, row.message().getToolEventId(), details)
                .targetType(targetType)
                .deviceId(machineId);
        withTarget(entry, row, targetType, machineId, details);
        withOutcome(entry, row);
        return new ToolAuditEvent(entry.build(), actorOf(row, machineId));
    }

    private static AuditTargetType targetTypeOf(FleetRow row, boolean hasHost) {
        if (Fleet.LIVE_QUERY.equals(row.type())) {
            return TENANT;
        }
        if (Fleet.INSTALLED_ALL_SELF_SERVICE_SOFTWARE.equals(row.type())) {
            return DEVICE;
        }
        AuditTargetType targetType = row.action().getTargetType();
        if (targetType != null) {
            return targetType;
        }
        return hasHost ? DEVICE : TENANT;
    }

    private static void withTarget(AuditEntry.AuditEntryBuilder entry, FleetRow row, AuditTargetType targetType,
                                   String machineId, Map<String, Object> details) {
        JsonNode fields = row.details();
        switch (targetType) {
            case FLEET_POLICY -> entry.targetId(text(fields, "policy_id"))
                    .targetName(takeNameOutOfDetails(fields, details, "policy_name"));
            case FLEET_QUERY -> entry.targetId(text(fields, "query_id"))
                    .targetName(takeNameOutOfDetails(fields, details, "query_name"));
            case FLEET_LABEL -> entry.targetId(text(fields, "label_id"))
                    .targetName(takeNameOutOfDetails(fields, details, "label_name"));
            case FLEET_PROFILE -> entry.targetName(takeNameOutOfDetails(fields, details, "profile_name"));
            case FLEET_SCRIPT -> entry.targetName(takeNameOutOfDetails(fields, details, "script_name"));
            case FLEET_SOFTWARE -> entry.targetId(text(fields, "software_title_id"))
                    .targetName(takeNameOutOfDetails(fields, details, "software_title"));
            case TOOL_ACCOUNT -> entry.targetId(firstNonNull(text(fields, USER_ID), text(row.row(), USER_ID)))
                    .targetName(firstNonNull(takeNameOutOfDetails(fields, details, USER_NAME),
                            takeNameOutOfDetails(fields, details, EMAIL),
                            text(row.row(), USER_NAME)));
            case TENANT -> entry.targetId(row.tenantId());
            case DEVICE -> withDevice(entry, machineId, text(fields, HOST_DISPLAY_NAME));
        }
    }

    private static String takeNameOutOfDetails(JsonNode fields, Map<String, Object> details, String nameField) {
        details.remove(nameField);
        return text(fields, nameField);
    }

    private static void withDevice(AuditEntry.AuditEntryBuilder entry, String machineId, String hostName) {
        entry.targetId(machineId).targetName(machineId == null ? hostName : null);
    }

    private static void withOutcome(AuditEntry.AuditEntryBuilder entry, FleetRow row) {
        if (Fleet.USER_FAILED_LOGIN.equals(row.type())) {
            entry.outcome(REFUSED).reason(INVALID_CREDENTIALS);
            return;
        }
        JsonNode fields = row.details();
        String status = text(fields, "status");
        boolean failed = row.type().startsWith(FAILED_PREFIX) || status != null && status.startsWith(FAILED_PREFIX);
        if (failed) {
            String reason = firstNonNull(text(fields, "failure_reason"), text(fields, "detail"),
                    exitCodeReasonOf(fields));
            entry.outcome(FAILURE).reason(reason);
        }
    }

    private static String exitCodeReasonOf(JsonNode fields) {
        String exitCode = text(fields, "exit_code");
        return exitCode == null ? null : "Exit code " + exitCode;
    }

    private static AuditActor actorOf(FleetRow row, String machineId) {
        JsonNode fields = row.details();
        if (Fleet.USER_FAILED_LOGIN.equals(row.type())) {
            String email = text(fields, EMAIL);
            return AuditActor.toolAccount(null, email, email);
        }
        boolean selfService = Fleet.INSTALLED_ALL_SELF_SERVICE_SOFTWARE.equals(row.type())
                || fields.path("self_service").asBoolean(false);
        if (selfService && machineId != null) {
            return AuditActor.endUser(machineId, List.of(), row.tenantId());
        }
        JsonNode raw = row.row();
        String userId = text(raw, USER_ID);
        boolean byFleet = userId == null || raw.path("fleet_initiated").asInt(0) == 1;
        return byFleet
                ? AuditActor.system(FLEET)
                : AuditActor.toolAccount(userId, text(raw, USER_NAME), text(raw, USER_EMAIL));
    }

    private List<ToolAuditEvent> specEvents(FleetRow row, String itemsField) {
        List<JsonNode> items = row.details().path(itemsField).valueStream().toList();
        AuditActor actor = actorOf(row, null);
        return IntStream.range(0, items.size())
                .mapToObj(index -> specEvent(row, items.get(index), index, actor))
                .toList();
    }

    private static ToolAuditEvent specEvent(FleetRow row, JsonNode item, int index, AuditActor actor) {
        Map<String, Object> details = detailsOf(row, item);
        String name = takeNameOutOfDetails(item, details, "name");
        AuditEntry entry = entryOf(row, itemIdOf(row, index), details)
                .targetName(name)
                .build();
        return new ToolAuditEvent(entry, actor);
    }

    private List<ToolAuditEvent> deletedQueryEvents(FleetRow row) {
        List<String> queryIds = row.details().path(QUERY_IDS).valueStream().map(ToolRows::text).toList();
        AuditActor actor = actorOf(row, null);
        return IntStream.range(0, queryIds.size())
                .mapToObj(index -> deletedQueryEvent(row, queryIds.get(index), index, actor))
                .toList();
    }

    private static ToolAuditEvent deletedQueryEvent(FleetRow row, String queryId, int index, AuditActor actor) {
        Map<String, Object> details = itemDetailsOf(row, QUERY_IDS);
        AuditEntry entry = entryOf(row, itemIdOf(row, index), details)
                .targetId(queryId)
                .build();
        return new ToolAuditEvent(entry, actor);
    }

    private List<ToolAuditEvent> transferEvents(FleetRow row) {
        List<JsonNode> hostIds = row.details().path(HOST_IDS).valueStream().toList();
        JsonNode hostNames = row.details().path(HOST_DISPLAY_NAMES);
        AuditActor actor = actorOf(row, null);
        return IntStream.range(0, hostIds.size())
                .mapToObj(index -> transferEvent(row, hostIds.get(index), text(hostNames.path(index)), index, actor))
                .toList();
    }

    private ToolAuditEvent transferEvent(FleetRow row, JsonNode hostId, String hostName, int index, AuditActor actor) {
        String machineId = machineIdOf(row.tenantId(), text(hostId));
        Map<String, Object> details = itemDetailsOf(row, HOST_IDS, HOST_DISPLAY_NAMES);
        details.put(HOST_ID, ToolRows.plain(hostId));
        details.put(HOST_DISPLAY_NAME, hostName);
        AuditEntry.AuditEntryBuilder entry = entryOf(row, itemIdOf(row, index), details).deviceId(machineId);
        withDevice(entry, machineId, hostName);
        return new ToolAuditEvent(entry.build(), actor);
    }

    private String machineIdOf(String tenantId, String hostId) {
        if (hostId == null) {
            return null;
        }
        CachedMachineInfo machine = machineIdCacheService.getMachine(tenantId, ToolType.FLEET_MDM, hostId);
        return machine == null ? null : machine.getMachineId();
    }

    private static AuditEntry.AuditEntryBuilder entryOf(FleetRow row, String id, Map<String, Object> details) {
        return AuditEntry.builder()
                .id(id)
                .occurredAt(ToolRows.toolTime(row.message()))
                .action(row.action())
                .outcome(SUCCESS)
                .tenantId(row.tenantId())
                .originTool(AuditOriginTool.FLEET)
                .details(details);
    }

    private static String itemIdOf(FleetRow row, int index) {
        return row.message().getToolEventId() + "-" + index;
    }

    private static Map<String, Object> itemDetailsOf(FleetRow row, String... itemFields) {
        Map<String, Object> details = detailsOf(row, row.details());
        List.of(itemFields).forEach(details::remove);
        return details;
    }

    private static Map<String, Object> detailsOf(FleetRow row, JsonNode fields) {
        Map<String, Object> details = ToolRows.baseDetails(row.message());
        fields.properties().forEach(field -> details.put(field.getKey(), ToolRows.plain(field.getValue())));
        return details;
    }

    private static Map<String, AuditAction> actions() {
        Map<String, AuditAction> actions = new HashMap<>();
        put(actions, FLEET_POLICY_CREATE, List.of(Fleet.CREATED_POLICY));
        put(actions, FLEET_POLICY_UPDATE, List.of(Fleet.EDITED_POLICY, Fleet.APPLIED_SPEC_POLICY));
        put(actions, FLEET_POLICY_DELETE, List.of(Fleet.DELETED_POLICY));
        put(actions, FLEET_QUERY_CREATE, List.of(Fleet.CREATED_SAVED_QUERY));
        put(actions, FLEET_QUERY_UPDATE, List.of(Fleet.EDITED_SAVED_QUERY, Fleet.APPLIED_SPEC_SAVED_QUERY));
        put(actions, FLEET_QUERY_DELETE, List.of(Fleet.DELETED_SAVED_QUERY, Fleet.DELETED_MULTIPLE_SAVED_QUERY));
        put(actions, FLEET_LABEL_CREATE, List.of(Fleet.CREATED_LABEL));
        put(actions, FLEET_LABEL_UPDATE, List.of(Fleet.EDITED_LABEL));
        put(actions, FLEET_LABEL_DELETE, List.of(Fleet.DELETED_LABEL));
        put(actions, FLEET_HOST_DELETE, List.of(Fleet.DELETED_HOST));
        put(actions, FLEET_HOST_TRANSFER, List.of(Fleet.TRANSFERRED_HOSTS));
        put(actions, FLEET_HOST_LOCK_ENABLE, List.of(Fleet.LOCKED_HOST, Fleet.COMPLETED_LOCK, Fleet.FAILED_LOCK));
        put(actions, FLEET_HOST_LOCK_DISABLE, List.of(Fleet.UNLOCKED_HOST, Fleet.FAILED_UNLOCK));
        put(actions, FLEET_HOST_WIPE_RUN, List.of(Fleet.WIPED_HOST, Fleet.COMPLETED_WIPE, Fleet.FAILED_WIPE));
        put(actions, FLEET_HOST_SECRET_VIEW, List.of(Fleet.READ_HOST_DISK_ENCRYPTION_KEY,
                Fleet.READ_HOST_UNLOCK_PIN, Fleet.VIEWED_HOST_RECOVERY_LOCK_PASSWORD, Fleet.READ_MANAGED_LOCAL_ACCOUNT,
                Fleet.RETRIEVED_HOST_MY_DEVICE_URL));
        put(actions, FLEET_SCRIPT_RUN, List.of(Fleet.RAN_SCRIPT, Fleet.RAN_SCRIPT_BATCH, Fleet.SCHEDULED_SCRIPT_BATCH));
        put(actions, FLEET_SCRIPT_CANCEL, List.of(Fleet.CANCELED_RUN_SCRIPT, Fleet.CANCELED_SCRIPT_BATCH));
        put(actions, FLEET_SOFTWARE_INSTALL, List.of(Fleet.INSTALLED_SOFTWARE, Fleet.INSTALLED_APP_STORE_APP,
                Fleet.INSTALLED_ALL_SELF_SERVICE_SOFTWARE));
        put(actions, FLEET_SOFTWARE_UNINSTALL, List.of(Fleet.UNINSTALLED_SOFTWARE));
        put(actions, FLEET_SOFTWARE_CANCEL, List.of(Fleet.CANCELED_INSTALL_SOFTWARE, Fleet.CANCELED_UNINSTALL_SOFTWARE,
                Fleet.CANCELED_INSTALL_APP_STORE_APP, Fleet.CANCELED_SETUP_EXPERIENCE));
        put(actions, FLEET_PROFILE_RESEND, List.of(Fleet.RESENT_CONFIGURATION_PROFILE,
                Fleet.RESENT_CONFIGURATION_PROFILE_BATCH));
        put(actions, FLEET_MDM_COMMAND_RUN, List.of(Fleet.CLEARED_PASSCODE));
        put(actions, DEVICE_LIVE_QUERY_RUN, List.of(Fleet.LIVE_QUERY));
        put(actions, FLEET_PROFILE_CREATE, List.of(Fleet.CREATED_MACOS_PROFILE, Fleet.CREATED_WINDOWS_PROFILE,
                Fleet.CREATED_DECLARATION_PROFILE, Fleet.CREATED_ANDROID_PROFILE));
        put(actions, FLEET_PROFILE_UPDATE, List.of(Fleet.EDITED_MACOS_PROFILE, Fleet.EDITED_WINDOWS_PROFILE,
                Fleet.EDITED_DECLARATION_PROFILE, Fleet.EDITED_ANDROID_PROFILE));
        put(actions, FLEET_PROFILE_DELETE, List.of(Fleet.DELETED_MACOS_PROFILE, Fleet.DELETED_WINDOWS_PROFILE,
                Fleet.DELETED_DECLARATION_PROFILE, Fleet.DELETED_ANDROID_PROFILE));
        put(actions, FLEET_SAVED_SCRIPT_CREATE, List.of(Fleet.ADDED_SCRIPT));
        put(actions, FLEET_SAVED_SCRIPT_UPDATE, List.of(Fleet.EDITED_SCRIPT, Fleet.UPDATED_SCRIPT));
        put(actions, FLEET_SAVED_SCRIPT_DELETE, List.of(Fleet.DELETED_SCRIPT));
        put(actions, FLEET_SOFTWARE_TITLE_CREATE, List.of(Fleet.ADDED_SOFTWARE, Fleet.ADDED_APP_STORE_APP));
        put(actions, FLEET_SOFTWARE_TITLE_UPDATE, List.of(Fleet.EDITED_SOFTWARE, Fleet.EDITED_APP_STORE_APP));
        put(actions, FLEET_SOFTWARE_TITLE_DELETE, List.of(Fleet.DELETED_SOFTWARE, Fleet.DELETED_APP_STORE_APP));
        put(actions, FLEET_SETTING_CHANGE, SETTING_TYPES);
        put(actions, FLEET_HOST_ENROLL, List.of(Fleet.FLEET_ENROLLED, Fleet.MDM_ENROLLED));
        put(actions, FLEET_HOST_UNENROLL, List.of(Fleet.MDM_UNENROLLED));
        put(actions, FLEET_HOST_SECRET_CHANGE, List.of(Fleet.ROTATED_HOST_RECOVERY_LOCK_PASSWORD,
                Fleet.ROTATED_MANAGED_LOCAL_ACCOUNT_PASSWORD, Fleet.SET_HOST_RECOVERY_LOCK_PASSWORD,
                Fleet.CREATED_MANAGED_LOCAL_ACCOUNT, Fleet.ESCROWED_DISK_ENCRYPTION_KEY,
                Fleet.FAILED_TO_ROTATE_MANAGED_LOCAL_ACCOUNT_PASSWORD));
        put(actions, FLEET_ACCOUNT_CREATE, List.of(Fleet.CREATED_USER, Fleet.USER_ADDED_BY_SSO));
        put(actions, FLEET_ACCOUNT_UPDATE, List.of(Fleet.CHANGED_USER_GLOBAL_ROLE, Fleet.DELETED_USER_GLOBAL_ROLE,
                Fleet.CHANGED_USER_TEAM_ROLE, Fleet.DELETED_USER_TEAM_ROLE));
        put(actions, FLEET_ACCOUNT_DELETE, List.of(Fleet.DELETED_USER));
        put(actions, FLEET_LOGIN, List.of(Fleet.USER_LOGGED_IN));
        put(actions, FLEET_LOGIN_FAIL, List.of(Fleet.USER_FAILED_LOGIN));
        put(actions, FLEET_ACTIVITY_OTHER, List.of(Fleet.INSTALLED_CERTIFICATE, Fleet.RESENT_CERTIFICATE,
                Fleet.FAILED_ENROLLMENT_PROFILE_RENEWAL, Fleet.EDITED_HOST_IDP_DATA,
                Fleet.HOST_BYPASSED_CONDITIONAL_ACCESS));
        return Map.copyOf(actions);
    }

    private static void put(Map<String, AuditAction> actions, AuditAction action, List<String> types) {
        types.forEach(type -> actions.put(type, action));
    }
}
