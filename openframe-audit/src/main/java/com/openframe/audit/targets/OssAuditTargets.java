package com.openframe.audit.targets;

import com.openframe.data.document.access.Role;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.knowledgebase.KnowledgeBaseImage;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItem;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.User;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import static com.openframe.data.document.audit.AuditTargetType.API_KEY;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.document.audit.AuditTargetType.DISK_ENCRYPTION;
import static com.openframe.data.document.audit.AuditTargetType.EXECUTION;
import static com.openframe.data.document.audit.AuditTargetType.IMAGE;
import static com.openframe.data.document.audit.AuditTargetType.INSTALL_CODE;
import static com.openframe.data.document.audit.AuditTargetType.INTEGRATED_TOOL;
import static com.openframe.data.document.audit.AuditTargetType.INVITATION;
import static com.openframe.data.document.audit.AuditTargetType.KB_ARTICLE;
import static com.openframe.data.document.audit.AuditTargetType.KB_FOLDER;
import static com.openframe.data.document.audit.AuditTargetType.MDM_PROFILE;
import static com.openframe.data.document.audit.AuditTargetType.OAUTH_CLIENT;
import static com.openframe.data.document.audit.AuditTargetType.ORGANIZATION;
import static com.openframe.data.document.audit.AuditTargetType.OS_UPDATE;
import static com.openframe.data.document.audit.AuditTargetType.OS_UPDATE_POLICY;
import static com.openframe.data.document.audit.AuditTargetType.OS_UPDATE_SETTINGS;
import static com.openframe.data.document.audit.AuditTargetType.ROLE;
import static com.openframe.data.document.audit.AuditTargetType.SCRIPT;
import static com.openframe.data.document.audit.AuditTargetType.SCRIPT_SCHEDULE;
import static com.openframe.data.document.audit.AuditTargetType.SOFTWARE_SCHEDULE;
import static com.openframe.data.document.audit.AuditTargetType.SSO_CONFIG;
import static com.openframe.data.document.audit.AuditTargetType.TAG;
import static com.openframe.data.document.audit.AuditTargetType.TENANT;
import static com.openframe.data.document.audit.AuditTargetType.TICKET;
import static com.openframe.data.document.audit.AuditTargetType.TICKET_STATUS;
import static com.openframe.data.document.audit.AuditTargetType.TIME_ENTRY;
import static com.openframe.data.document.audit.AuditTargetType.USER;

@Component
public class OssAuditTargets implements AuditTargetProvider {

    private static final String INSTALL_LINK_NAME = "link";

    @Override
    public List<AuditTarget<?>> targets() {
        return List.of(
                AuditTarget.of(TICKET, Ticket.class, OssAuditTargets::ticketName)
                        .withOrganizationId(Ticket::getOrganizationId)
                        .withDeviceId(Ticket::getDeviceId)
                        .withIgnoredFields(Set.of("lastActivityAt", "awaitingClientSince", "hasPendingApproval"))
                        .withMaskedFields(Set.of("requesterPerson.name", "requesterPerson.phone")),
                AuditTarget.of(DEVICE, Machine.class, Machine::deviceName)
                        .withIdField("machineId")
                        .withOrganizationId(Machine::getOrganizationId)
                        .withDeviceId(Machine::getMachineId)
                        .withIgnoredFields(Set.of("lastSeen", "telemetryStatus", "packageManagers", "packageManagerDetails",
                                "securityState",
                                "complianceState", "securityAlerts", "lastSecurityScan", "lastComplianceScan",
                                "stuckNotifiedAt", "pendingSince", "hostFactsCheckedAt", "computerName", "directorySources",
                                "directoryUserLink", "directoryUserIds", "directoryUserName",
                                "organizationAssignedAt", "agentVersionKey", "enrolledVia")),
                AuditTarget.of(USER, User.class, User::nameOrEmail)
                        .withIgnoredFields(Set.of("crmSynced", "lastLogin"))
                        .withMaskedFields(Set.of("passwordHash")),
                AuditTarget.of(ORGANIZATION, Organization.class, Organization::getName)
                        .withIdField("organizationId")
                        .withOrganizationId(Organization::getOrganizationId),
                AuditTarget.of(TENANT, Tenant.class, Tenant::getName)
                        .withTenantId(Tenant::getId),
                AuditTarget.of(SCRIPT, Script.class, Script::getName)
                        .withIgnoredFields(Set.of("contentHash"))
                        .withMaskedFields(Set.of("scriptBody", "envVars.value", "defaultArgs")),
                AuditTarget.of(OS_UPDATE, OsUpdate.class, OsUpdate::getDisplayName),
                AuditTarget.of(OS_UPDATE_POLICY, OsUpdatePolicy.class, OsUpdatePolicy::getName),
                AuditTarget.of(OS_UPDATE_SETTINGS, OsUpdateSettings.class, _ -> null)
                        .withIdField(AuditTarget.TENANT_ID_FIELD),
                AuditTarget.of(DISK_ENCRYPTION, WindowsDiskEncryptionSettings.class, _ -> null)
                        .withIdField(AuditTarget.TENANT_ID_FIELD)
                        .withIgnoredFields(Set.of("generation", "lastResync")),
                AuditTarget.of(MDM_PROFILE, WindowsMdmProfile.class, WindowsMdmProfile::getName)
                        .withIgnoredFields(Set.of("nameKey", "leaseOwner", "leaseUntil", "assignmentGeneration",
                                "pendingAssignment", "state", "automaticTicketEnabledAt"))
                        .withMaskedFields(Set.of("payload")),
                AuditTarget.of(SCRIPT_SCHEDULE, ScheduleScript.class, ScheduleScript::getName)
                        .withIgnoredFields(Set.of("nextRunAt", "lastRunAt"))
                        .withMaskedFields(Set.of("scriptCustomParams.args", "scriptCustomParams.value")),
                AuditTarget.of(SOFTWARE_SCHEDULE, SoftwareSchedule.class, SoftwareSchedule::getName)
                        .withIgnoredFields(Set.of("nextRunAt", "lastRunAt")),
                AuditTarget.of(EXECUTION, ScriptExecution.class, OssAuditTargets::scriptExecutionName)
                        .withDeviceId(ScriptExecution::getMachineId)
                        .withIgnoredFields(Set.of("waiting"))
                        .withMaskedFields(Set.of("stdout", "stderr", "error")),
                AuditTarget.of(EXECUTION, CommandExecution.class, CommandExecution::getExecutionId)
                        .withDeviceId(CommandExecution::getMachineId)
                        .withMaskedFields(Set.of("stdout", "stderr", "error")),
                AuditTarget.of(TAG, Tag.class, Tag::getKey),
                AuditTarget.of(KB_ARTICLE, KnowledgeBaseItem.class, KnowledgeBaseItem::getName)
                        .withMaskedFields(Set.of("content")),
                AuditTarget.of(KB_FOLDER, KnowledgeBaseItem.class, KnowledgeBaseItem::getName)
                        .withMaskedFields(Set.of("content")),
                AuditTarget.of(IMAGE, KnowledgeBaseImage.class, KnowledgeBaseImage::getFileName),
                AuditTarget.of(TICKET_STATUS, TicketStatusDefinition.class, TicketStatusDefinition::getName),
                AuditTarget.of(TIME_ENTRY, TimeEntry.class, OssAuditTargets::timeEntryName)
                        .withOrganizationId(TimeEntry::getOrganizationId),
                AuditTarget.of(ROLE, Role.class, Role::getName)
                        .withIgnoredFields(Set.of("createdAt")),
                AuditTarget.of(API_KEY, ApiKey.class, ApiKey::getName)
                        .withMaskedFields(Set.of("hashedKey")),
                AuditTarget.of(INSTALL_CODE, InstallCode.class, OssAuditTargets::installCodeName)
                        .withOrganizationId(InstallCode::getOrganizationId)
                        .withMaskedFields(Set.of("codeHash", "linkTokenHash"))
                        .withIgnoredFields(Set.of("lastUsedAt", "enrolledCount")),
                AuditTarget.of(INTEGRATED_TOOL, IntegratedTool.class, IntegratedTool::getName)
                        .withMaskedFields(Set.of("credentials", "debeziumConnectors")),
                AuditTarget.of(INVITATION, Invitation.class, Invitation::getEmail)
                        .withSecretId(true),
                AuditTarget.of(OAUTH_CLIENT, OAuthClient.class, OAuthClient::getClientId)
                        .withDeviceId(OAuthClient::getMachineId)
                        .withMaskedFields(Set.of("clientSecret")),
                AuditTarget.of(SSO_CONFIG, SSOConfig.class, SSOConfig::getProvider)
                        .withIdField("provider")
                        .withMaskedFields(Set.of("clientSecret")));
    }

    public static String ticketName(Ticket ticket) {
        return StringUtils.hasText(ticket.getTitle()) ? ticket.getTitle() : String.valueOf(ticket.getTicketNumber());
    }

    private static String scriptExecutionName(ScriptExecution execution) {
        return Objects.requireNonNullElse(execution.getPackageName(), execution.getExecutionId());
    }

    private static String installCodeName(InstallCode installCode) {
        String platform = installCode.getPlatform();
        return StringUtils.hasText(platform) ? platform : INSTALL_LINK_NAME;
    }

    private static String timeEntryName(TimeEntry entry) {
        if (StringUtils.hasText(entry.getTicketTitle())) {
            return entry.getTicketTitle();
        }
        return entry.getTicketNumber() == null ? null : String.valueOf(entry.getTicketNumber());
    }
}
