package com.openframe.api.service;

import com.openframe.api.dto.AgentRegistrationSecretResponse;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.NotificationSettingsView;
import com.openframe.api.dto.NotificationTypeSettingInput;
import com.openframe.api.dto.SSOConfigRequest;
import com.openframe.api.dto.SSOConfigResponse;
import com.openframe.api.dto.SSODomainVerificationResponse;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventSummary;
import com.openframe.api.dto.audit.LogDetails;
import com.openframe.api.dto.invitation.InvitationResponse;
import com.openframe.api.dto.timetracking.CreateTimeEntryCommand;
import com.openframe.api.dto.timetracking.UpdateTimeEntryCommand;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.targets.ToolCredentialParts;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.notification.NotificationSettingGroup;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolCredentials;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static com.openframe.data.document.audit.AuditAction.AGENT_REGISTRATION_SECRET_ROTATE;
import static com.openframe.data.document.audit.AuditAction.AUDIT_LOG_VIEW;
import static com.openframe.data.document.audit.AuditAction.AUTH_PASSWORD_LOGIN_TOGGLE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_UNINSTALL_REQUEST;
import static com.openframe.data.document.audit.AuditAction.INVITATION_CREATE;
import static com.openframe.data.document.audit.AuditAction.LOG_EVENT_VIEW;
import static com.openframe.data.document.audit.AuditAction.NOTIFICATION_SETTINGS_UPDATE;
import static com.openframe.data.document.audit.AuditAction.PLATFORM_OAUTH_CLIENT_REGISTER;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_DELETE;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_SET;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_TOGGLE;
import static com.openframe.data.document.audit.AuditAction.SSO_DOMAIN_VERIFY;
import static com.openframe.data.document.audit.AuditAction.TIME_ENTRY_CREATE;
import static com.openframe.data.document.audit.AuditAction.TIME_ENTRY_DELETE;
import static com.openframe.data.document.audit.AuditAction.TIME_ENTRY_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TOOL_CREDENTIALS_VIEW;
import static com.openframe.data.document.audit.AuditAction.USER_OWNERSHIP_TRANSFER;
import static com.openframe.data.document.audit.AuditAction.USER_OWN_ACCOUNT_DELETE;
import static com.openframe.data.document.audit.AuditDetailKey.ACTIONS;
import static com.openframe.data.document.audit.AuditDetailKey.ACTOR_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ACTOR_TYPES;
import static com.openframe.data.document.audit.AuditDetailKey.ALLOWED_DOMAINS;
import static com.openframe.data.document.audit.AuditDetailKey.AUTO_PROVISION_USERS;
import static com.openframe.data.document.audit.AuditDetailKey.CLIENT_ID;
import static com.openframe.data.document.audit.AuditDetailKey.DEACTIVATED_SECRET_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.DEVICE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.DOMAIN;
import static com.openframe.data.document.audit.AuditDetailKey.DURATION_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.ENABLED;
import static com.openframe.data.document.audit.AuditDetailKey.EVENT_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.FIELDS;
import static com.openframe.data.document.audit.AuditDetailKey.GRANT_TYPES;
import static com.openframe.data.document.audit.AuditDetailKey.INGEST_DAY;
import static com.openframe.data.document.audit.AuditDetailKey.MS_TENANT_ID;
import static com.openframe.data.document.audit.AuditDetailKey.MUTED_GROUPS;
import static com.openframe.data.document.audit.AuditDetailKey.OCCURRED_FROM;
import static com.openframe.data.document.audit.AuditDetailKey.OCCURRED_TO;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.OUTCOMES;
import static com.openframe.data.document.audit.AuditDetailKey.ROLES;
import static com.openframe.data.document.audit.AuditDetailKey.SCOPES;
import static com.openframe.data.document.audit.AuditDetailKey.SEARCH;
import static com.openframe.data.document.audit.AuditDetailKey.SECRET_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.STARTED_AT;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS;
import static com.openframe.data.document.audit.AuditDetailKey.TARGET_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TARGET_TYPES;
import static com.openframe.data.document.audit.AuditDetailKey.TICKET_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TOOL_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.TOP_LEVEL_ONLY;
import static com.openframe.data.document.audit.AuditDetailKey.USER_ID;
import static com.openframe.data.document.audit.AuditDetailKey.WITHOUT_ORGANIZATION;
import static com.openframe.data.document.sso.SSOConfig.OPENFRAME_PROVIDER;
import static com.openframe.data.document.user.UserStatus.SELF_DELETED;
import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

@Component
@RequiredArgsConstructor
public class ApiServiceAudit {

    private final AuditedMethodRunner auditedMethodRunner;
    private final AuditRecorder auditRecorder;

    public GenericQueryResult<AuditEventSummary> viewAuditLog(AuditEventFilterCriteria criteria,
                                                              Supplier<GenericQueryResult<AuditEventSummary>> find) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put(OCCURRED_FROM.getKey(), criteria.getOccurredFrom());
        details.put(OCCURRED_TO.getKey(), criteria.getOccurredTo());
        details.put(ACTOR_TYPES.getKey(), criteria.getActorTypes());
        details.put(ACTOR_IDS.getKey(), criteria.getActorIds());
        details.put(ACTIONS.getKey(), criteria.getActions());
        details.put(OUTCOMES.getKey(), criteria.getOutcomes());
        details.put(TARGET_TYPES.getKey(), criteria.getTargetTypes());
        details.put(TARGET_IDS.getKey(), criteria.getTargetIds());
        details.put(ORGANIZATION_IDS.getKey(), criteria.getOrganizationIds());
        details.put(WITHOUT_ORGANIZATION.getKey(), criteria.isWithoutOrganization() ? true : null);
        details.put(DEVICE_IDS.getKey(), criteria.getDeviceIds());
        details.put(TOP_LEVEL_ONLY.getKey(), criteria.isTopLevelOnly() ? true : null);
        details.put(SEARCH.getKey(), hasText(criteria.getSearch()) ? criteria.getSearch() : null);
        String organizationId = isOneId(criteria.getOrganizationIds()) && !criteria.isWithoutOrganization()
                ? criteria.getOrganizationIds().getFirst() : null;
        AuditCall auditCall = AuditCall.of(AUDIT_LOG_VIEW, null, details)
                .withOrganizationIdOf(_ -> organizationId)
                .withOncePerHourWithoutTarget(true);
        return auditedMethodRunner.run(auditCall, find::get);
    }

    private static boolean isOneId(List<String> ids) {
        return !isEmpty(ids) && ids.size() == 1;
    }

    public LogDetails viewLogDetails(String toolEventId, String toolType, String eventType, String ingestDay,
                                     Supplier<LogDetails> find) {
        Map<String, Object> details = Map.of(TOOL_TYPE.getKey(), toolType, EVENT_TYPE.getKey(), eventType,
                INGEST_DAY.getKey(), ingestDay);
        AuditCall auditCall = AuditCall.of(LOG_EVENT_VIEW, toolEventId, details)
                .withOrganizationIdOf(result -> result instanceof LogDetails found ? found.getOrganizationId() : null)
                .withDeviceIdOf(result -> result instanceof LogDetails found ? found.getDeviceId() : null);
        return auditedMethodRunner.run(auditCall, find::get);
    }

    public void updateOAuthClientSecret(OAuthClient client, Runnable update) {
        Map<String, Object> details = Map.of(CLIENT_ID.getKey(), client.getClientId());
        auditedMethodRunner.run(PLATFORM_OAUTH_CLIENT_REGISTER, client.getId(), details, update);
    }

    public void createOAuthClient(OAuthClient client, Supplier<OAuthClient> save) {
        Map<String, Object> details = Map.of(CLIENT_ID.getKey(), client.getClientId(),
                GRANT_TYPES.getKey(), List.of(client.getGrantTypes()), SCOPES.getKey(), List.of(client.getScopes()));
        AuditCall auditCall = AuditCall.of(PLATFORM_OAUTH_CLIENT_REGISTER, null, details)
                .withCompare(false)
                .withTargetIdInResult(true)
                .withTargetIdFromResult(saved -> ((OAuthClient) saved).getId());
        auditedMethodRunner.run(auditCall, save::get);
    }

    private record SsoSettings(String clientId, String msTenantId, Boolean autoProvisionUsers,
                               List<String> allowedDomains, Boolean enabled) {
    }

    public SSOConfigResponse setSsoConfig(String provider, SSOConfigRequest request, BooleanSupplier isNewConfig,
                                          Supplier<SSOConfigResponse> save) {
        SsoSettings requested = new SsoSettings(request.getClientId(), request.getMsTenantId(),
                request.getAutoProvisionUsers(), request.getAllowedDomains(), null);
        boolean isNew = auditedMethodRunner.isEnabled() && isNewConfig.getAsBoolean();
        AuditCall auditCall = AuditCall.of(SSO_CONFIG_SET, provider)
                .withTargetNameOf(_ -> provider)
                .withDetailsFromResult(result -> detailsOfSet(requested, (SSOConfigResponse) result, isNew));
        return auditedMethodRunner.run(auditCall, save::get);
    }

    private static Map<String, Object> detailsOfSet(SsoSettings requested, SSOConfigResponse saved, boolean isNew) {
        if (saved == null) {
            return settingsOf(requested);
        }
        if (!isNew) {
            return Map.of();
        }
        return settingsOf(savedSettingsOf(saved));
    }

    private static Map<String, Object> settingsOf(SsoSettings settings) {
        Map<String, Object> details = new HashMap<>();
        details.put(CLIENT_ID.getKey(), settings.clientId());
        details.put(MS_TENANT_ID.getKey(), settings.msTenantId());
        details.put(AUTO_PROVISION_USERS.getKey(), settings.autoProvisionUsers());
        details.put(ALLOWED_DOMAINS.getKey(), settings.allowedDomains());
        details.put(ENABLED.getKey(), settings.enabled());
        return details;
    }

    private static SsoSettings savedSettingsOf(SSOConfigResponse saved) {
        return new SsoSettings(saved.getClientId(), saved.getMsTenantId(), saved.isAutoProvisionUsers(),
                saved.getAllowedDomains(), saved.isEnabled());
    }

    public SSODomainVerificationResponse verifySsoDomain(String provider, String domain,
                                                         Supplier<SSODomainVerificationResponse> verify) {
        AuditCall auditCall = AuditCall.of(SSO_DOMAIN_VERIFY, provider, Map.of(DOMAIN.getKey(), domain))
                .withTargetNameOf(_ -> provider);
        return auditedMethodRunner.run(auditCall, verify::get);
    }

    public void toggleSsoConfig(String provider, boolean passwordLogin, boolean enabled, BooleanSupplier toggle) {
        AuditAction action = passwordLogin ? AUTH_PASSWORD_LOGIN_TOGGLE : SSO_CONFIG_TOGGLE;
        String targetId = passwordLogin ? OPENFRAME_PROVIDER : provider;
        auditedMethodRunner.runWhenChanged(action, action.getTargetType(), targetId, Map.of(ENABLED.getKey(), enabled),
                toggle);
    }

    public void deleteSsoConfig(String provider, boolean passwordLogin, BooleanSupplier delete) {
        AuditAction action = passwordLogin ? AUTH_PASSWORD_LOGIN_TOGGLE : SSO_CONFIG_DELETE;
        Map<String, Object> details = passwordLogin ? Map.of(ENABLED.getKey(), true) : Map.of();
        String targetId = passwordLogin ? OPENFRAME_PROVIDER : provider;
        AuditCall auditCall = AuditCall.of(action, action.getTargetType(), targetId, details)
                .withCompare(false)
                .withStoreIf(Boolean.TRUE::equals)
                .withTargetNameOf(_ -> targetId);
        auditedMethodRunner.run(auditCall, delete::getAsBoolean);
    }

    private record NotificationState(boolean enabled, List<String> mutedGroups) {
    }

    private record SavedSettings(NotificationSettingsView before, NotificationSettingsView after) {
    }

    public NotificationSettingsView updateNotificationSettings(String userId, Boolean enabled,
                                                               List<NotificationTypeSettingInput> typeSettings,
                                                               Supplier<NotificationSettingsView> current,
                                                               Supplier<NotificationSettingsView> update) {
        AuditCall auditCall = AuditCall.of(NOTIFICATION_SETTINGS_UPDATE, userId)
                .withCompare(false)
                .withDetailsFromResult(result -> result == null ? askedDetailsOf(enabled, typeSettings) : null)
                .withChangesFromResult(result -> changesOf((SavedSettings) result));
        return auditedMethodRunner.run(auditCall, () -> saveSettings(current, update)).after();
    }

    private static Map<String, Object> askedDetailsOf(Boolean enabled,
                                                      List<NotificationTypeSettingInput> typeSettings) {
        Map<String, Object> asked = new HashMap<>();
        asked.put(ENABLED.getKey(), enabled);
        asked.put(MUTED_GROUPS.getKey(), typeSettings == null ? null : askedMutedGroupsOf(typeSettings));
        return asked;
    }

    private static List<NotificationSettingGroup> askedMutedGroupsOf(List<NotificationTypeSettingInput> typeSettings) {
        return typeSettings.stream()
                .filter(setting -> !setting.isEnabled())
                .map(NotificationTypeSettingInput::getGroup)
                .toList();
    }

    private static Map<String, AuditChange> changesOf(SavedSettings saved) {
        NotificationState before = stateOf(saved.before());
        NotificationState after = stateOf(saved.after());
        Map<String, AuditChange> changes = new LinkedHashMap<>();
        if (before.enabled() != after.enabled()) {
            changes.put(ENABLED.getKey(), new AuditChange(before.enabled(), after.enabled()));
        }
        if (!before.mutedGroups().equals(after.mutedGroups())) {
            changes.put(MUTED_GROUPS.getKey(), new AuditChange(before.mutedGroups(), after.mutedGroups()));
        }
        return changes;
    }

    private static NotificationState stateOf(NotificationSettingsView settings) {
        return new NotificationState(settings.isEnabled(), mutedGroupsOf(settings));
    }

    private static List<String> mutedGroupsOf(NotificationSettingsView settings) {
        return settings.getTypeSettings().stream()
                .filter(setting -> !setting.isEnabled())
                .map(setting -> setting.getGroup().name())
                .toList();
    }

    private SavedSettings saveSettings(Supplier<NotificationSettingsView> current,
                                       Supplier<NotificationSettingsView> update) {
        NotificationSettingsView before = auditedMethodRunner.isEnabled() ? current.get() : null;
        return new SavedSettings(before, update.get());
    }

    public TimeEntry createTimeEntry(CreateTimeEntryCommand cmd, Supplier<TimeEntry> create) {
        Map<String, Object> details =
                entryDetails(cmd.getUserId(), cmd.getTicketId(), cmd.getDurationSeconds(), cmd.getStartedAt());
        AuditCall auditCall = AuditCall.of(TIME_ENTRY_CREATE, null, details)
                .withTargetIdInResult(true)
                .withTargetIdFromResult(created -> ((TimeEntry) created).getId())
                .withOrganizationIdOf(result -> result == null ? cmd.getOrganizationId() : null);
        return auditedMethodRunner.run(auditCall, create::get);
    }

    private static Map<String, Object> entryDetails(String userId, String ticketId, Long durationSeconds,
                                                    Instant startedAt) {
        Map<String, Object> details = new HashMap<>();
        details.put(USER_ID.getKey(), userId);
        details.put(TICKET_IDS.getKey(), hasText(ticketId) ? List.of(ticketId) : null);
        details.put(DURATION_SECONDS.getKey(), durationSeconds);
        details.put(STARTED_AT.getKey(), startedAt);
        return details;
    }

    public TimeEntry updateTimeEntry(UpdateTimeEntryCommand cmd, Supplier<TimeEntry> update) {
        AuditCall auditCall = AuditCall.of(TIME_ENTRY_UPDATE, cmd.getId())
                .withDetailsFromResult(result -> result == null
                        ? entryDetails(cmd.getUserId(), cmd.getTicketId(), cmd.getDurationSeconds(), cmd.getStartedAt())
                        : null);
        return auditedMethodRunner.run(auditCall, update::get);
    }

    public boolean deleteTimeEntry(String entryId, Supplier<Optional<TimeEntry>> find, BooleanSupplier delete) {
        Map<String, Object> details = auditedMethodRunner.isEnabled()
                ? find.get().map(ApiServiceAudit::entryDetails).orElse(null)
                : null;
        AuditCall auditCall = AuditCall.of(TIME_ENTRY_DELETE, entryId, details).withStoreIf(Boolean.TRUE::equals);
        return auditedMethodRunner.run(auditCall, delete::getAsBoolean);
    }

    private static Map<String, Object> entryDetails(TimeEntry entry) {
        return entryDetails(entry.getUserId(), entry.getTicketId(), entry.getDurationSeconds(), entry.getStartedAt());
    }

    public ToolCredentials viewToolCredentials(IntegratedTool tool, Predicate<String> asked) {
        ToolCredentials credentials = tool.getCredentials();
        List<String> sentParts = ToolCredentialParts.sent(credentials, asked);
        AuditCall auditCall = AuditCall.of(TOOL_CREDENTIALS_VIEW, tool.getId(), Map.of(FIELDS.getKey(), sentParts))
                .withStoreIf(_ -> !sentParts.isEmpty());
        return auditedMethodRunner.run(auditCall, () -> credentials);
    }

    public static final class SecretRotation {

        private final Map<String, Object> details = new HashMap<>();

        public void deactivated(String secretId) {
            details.put(DEACTIVATED_SECRET_IDS.getKey(), List.of(secretId));
        }

        public void saved(String secretId) {
            details.put(SECRET_IDS.getKey(), List.of(secretId));
        }
    }

    public AgentRegistrationSecretResponse rotateRegistrationSecret(
            Function<SecretRotation, AgentRegistrationSecretResponse> rotate) {
        SecretRotation rotation = new SecretRotation();
        AuditCall auditCall = AuditCall.of(AGENT_REGISTRATION_SECRET_ROTATE, null, rotation.details).withCompare(false);
        return auditedMethodRunner.run(auditCall, () -> rotate.apply(rotation));
    }

    public void requestUninstall(String machineId, Runnable uninstall) {
        AuditCall auditCall = AuditCall.of(DEVICE_UNINSTALL_REQUEST, machineId).withStoreIfUnchanged(_ -> true);
        auditedMethodRunner.runWithoutResult(auditCall, uninstall);
    }

    public InvitationResponse inviteUser(String email, Supplier<InvitationResponse> create) {
        AuditCall auditCall = AuditCall.of(INVITATION_CREATE, null)
                .withCompare(false)
                .withTargetIdInResult(true)
                .withTargetIdFromResult(result -> ((InvitationResponse) result).getId())
                .withTargetNameOf(_ -> email.toLowerCase(Locale.ROOT));
        return auditedMethodRunner.run(auditCall, create::get);
    }

    public void recordInvitationRefused(String email, String reason) {
        auditRecorder.record(AuditEntry.builder()
                .action(INVITATION_CREATE)
                .outcome(AuditOutcome.REFUSED)
                .reason(reason)
                .targetName(email.toLowerCase(Locale.ROOT))
                .build());
    }

    public void deleteOwnAccount(String userId, BooleanSupplier delete) {
        AuditCall auditCall = AuditCall.of(USER_OWN_ACCOUNT_DELETE, userId)
                .withCompare(false)
                .withStoreIf(Boolean.TRUE::equals)
                .withDetailsFromResult(deleted -> Boolean.TRUE.equals(deleted)
                        ? Map.of(STATUS.getKey(), SELF_DELETED.name()) : Map.of());
        AuditActor actorWithoutNameAndEmail = auditRecorder.context().actor().withName(null).withEmail(null);
        AuditContext context = auditRecorder.context(actorWithoutNameAndEmail);
        auditRecorder.runInContext(context, () -> auditedMethodRunner.run(auditCall, delete::getAsBoolean));
    }

    public void recordOwnerDemoted(String requesterId, List<String> rolesBefore, List<String> rolesAfter) {
        auditRecorder.record(AuditEntry.builder()
                .action(USER_OWNERSHIP_TRANSFER)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(requesterId)
                .changes(Map.of(ROLES.getKey(), new AuditChange(rolesBefore, rolesAfter)))
                .build());
    }
}
