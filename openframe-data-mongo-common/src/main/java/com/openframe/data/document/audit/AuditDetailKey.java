package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuditDetailKey {
    ACCENT_COLOR("accentColor"),
    ACT_AS("actAs"),
    AGENT_TYPE("agentType"),
    API_KEY_SAVED("apiKeySaved"),
    APPLICATION_THEME("applicationTheme"),
    APPROVAL_REQUEST_ID("approvalRequestId"),
    APPROVAL_TYPE("approvalType"),
    APPROVED("approved"),
    ASSISTANT_NAME("assistantName"),
    ATTACHMENT_IDS("attachmentIds"),
    CATEGORIES("categories"),
    CHAT_ATTACHMENT_IDS("chatAttachmentIds"),
    CHAT_TYPE("chatType"),
    FILE_NAMES("fileNames"),
    MODE("mode"),
    MODEL_NAME("modelName"),
    OFFER_ID("offerId"),
    OPERATION_CODES("operationCodes"),
    ORIGIN("origin"),
    OVERRIDES("overrides"),
    PROVIDER("provider"),
    RATING("rating"),
    REQUESTED_BY("requestedBy"),
    RULE_CHANGES("ruleChanges"),
    RULES("rules"),
    STATUS("status"),
    TEMPLATE_ID("templateId"),
    TICKET_ID("ticketId"),
    TOOL("tool"),
    TOOL_TYPE("toolType"),
    TOOLS("tools"),
    TRIGGER("trigger"),
    VIA("via"),
    VIEW("view");

    private final String key;
}
