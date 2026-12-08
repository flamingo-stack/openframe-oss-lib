package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuditVia {
    AI_TITLE("ai-title"),
    APPROVAL("approval"),
    CLIENT_MESSAGE("client-message"),
    DIALOG("dialog"),
    DIRECT_MODE("direct-mode"),
    ESCALATION("escalation"),
    FAE_CLOSURE("fae-closure"),
    FORM("form"),
    INACTIVITY("inactivity"),
    LEGACY_REPAIR("legacy-repair"),
    RATING("rating"),
    TICKET_ARCHIVE("ticket-archive"),
    TICKET_CREATED("ticket-created"),
    TICKET_REOPEN("ticket-reopen"),
    TICKET_REPLY("ticket-reply"),
    TICKET_TRANSITION("ticket-transition");

    private final String value;
}
