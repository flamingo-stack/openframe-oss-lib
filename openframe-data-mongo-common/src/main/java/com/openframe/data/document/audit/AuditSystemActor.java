package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuditSystemActor {
    AGENT_LOG_KEY_SETUP("agent-log-key-setup"),
    AI_BUDGET_GUARD("ai-budget-guard"),
    CLIENT_FEATURE_FLAGS_ROLLOUT("client-feature-flags-rollout"),
    CLIENT_UPDATE_ROLLOUT("client-update-rollout"),
    COMMAND_EXECUTION_WATCHDOG("command-execution-watchdog"),
    CONVERSATION_QUALITY_DELIVERY("conversation-quality-delivery"),
    DATA_MIGRATION("data-migration"),
    DELIVERY_ROLLOUT("delivery-rollout"),
    DELIVERY_SWEEP("delivery-sweep"),
    DIALOG_AUTO_RESOLUTION("dialog-auto-resolution"),
    DIRECTORY_CONSENT_OUTCOME("directory-consent-outcome"),
    FLEET("Fleet"),
    GOOGLE_WORKSPACE_SYNC("google-workspace-sync"),
    GUARDRAIL_TEMPLATE_SYNC("guardrail-template-sync"),
    INCIDENT_TICKET_RESOLUTION("incident-ticket-resolution"),
    INSIGHT_SNOOZE_EXPIRY("insight-snooze-expiry"),
    MESHCENTRAL("MeshCentral"),
    MICROSOFT_365_SYNC("microsoft-365-sync"),
    MICROSOFT_365_TIER_RECHECK("microsoft-365-tier-recheck"),
    OS_UPDATE_INSTALL_SWEEP("os-update-install-sweep"),
    OS_UPDATE_POLICY_INSTALL("os-update-policy-install"),
    OS_UPDATE_RESTART_DEADLINE("os-update-restart-deadline"),
    PACKAGE_AUTO_UPDATE("package-auto-update"),
    PACKAGE_MANAGER_BOOTSTRAP("package-manager-bootstrap"),
    RECORDING_FAILURE_DETECTION("recording-failure-detection"),
    RECORDING_LISTING("recording-listing"),
    RECORDING_RETENTION("recording-retention"),
    RECORDING_STORAGE("recording-storage"),
    REMOTE_ACCESS("remote-access"),
    REMOTE_ACCESS_SWEEP("remote-access-sweep"),
    SCRIPT_DELIVERY_RETRY("script-delivery-retry"),
    SCRIPT_EXECUTION_WATCHDOG("script-execution-watchdog"),
    SCRIPT_SCHEDULE_FIRE("script-schedule-fire"),
    SOFTWARE_BUNDLE_DISPATCH("software-bundle-dispatch"),
    SOFTWARE_SCHEDULE_FIRE("software-schedule-fire"),
    TENANT_TOOL_SETUP("tenant-tool-setup"),
    TOOL_AGENT_UPDATE_ROLLOUT("tool-agent-update-rollout");

    private final String actorName;
}
