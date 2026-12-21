package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuditSystemActor {
    AI_BUDGET_GUARD("ai-budget-guard"),
    CONVERSATION_QUALITY_DELIVERY("conversation-quality-delivery"),
    DATA_MIGRATION("data-migration"),
    DIALOG_AUTO_RESOLUTION("dialog-auto-resolution"),
    DIRECTORY_CONSENT_OUTCOME("directory-consent-outcome"),
    FLEET("Fleet"),
    GOOGLE_WORKSPACE_SYNC("google-workspace-sync"),
    GUARDRAIL_TEMPLATE_SYNC("guardrail-template-sync"),
    INSIGHT_SNOOZE_EXPIRY("insight-snooze-expiry"),
    MESHCENTRAL("MeshCentral"),
    MICROSOFT_365_SYNC("microsoft-365-sync"),
    MICROSOFT_365_TIER_RECHECK("microsoft-365-tier-recheck"),
    RECORDING_FAILURE_DETECTION("recording-failure-detection"),
    RECORDING_LISTING("recording-listing"),
    RECORDING_RETENTION("recording-retention"),
    RECORDING_STORAGE("recording-storage"),
    REMOTE_ACCESS("remote-access"),
    REMOTE_ACCESS_SWEEP("remote-access-sweep");

    private final String actorName;
}
