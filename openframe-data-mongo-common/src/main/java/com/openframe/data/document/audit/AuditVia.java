package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * What caused an audited change, stored in the event's {@code via} detail.
 * <p>
 * The same action can happen through different paths: a chat is resolved by a rating,
 * by Fae closing it, or by its ticket closing. The action and the actor alone can't tell
 * these apart, so {@code via} names the path. Each value stores its lowercase text,
 * for example {@code fae-closure}.
 */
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
    TICKET_CREATION("ticket-creation"),
    TICKET_REOPEN("ticket-reopen"),
    TICKET_REPLY("ticket-reply"),
    TICKET_TRANSITION("ticket-transition");

    private final String value;
}
