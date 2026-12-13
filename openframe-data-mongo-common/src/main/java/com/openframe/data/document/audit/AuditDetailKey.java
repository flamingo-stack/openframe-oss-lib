package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuditDetailKey {
    ACT_AS("actAs"),
    APPROVAL_TYPE("approvalType"),
    CATEGORIES("categories"),
    CHAT_TYPE("chatType"),
    OFFER_ID("offerId"),
    OPERATION_CODES("operationCodes"),
    ORIGIN("origin"),
    REQUESTED_BY("requestedBy"),
    RULES("rules"),
    TOOL("tool"),
    TOOL_TYPE("toolType"),
    TOOLS("tools"),
    TRIGGER("trigger");

    private final String key;
}
