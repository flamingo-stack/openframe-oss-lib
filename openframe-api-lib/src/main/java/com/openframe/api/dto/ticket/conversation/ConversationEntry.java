package com.openframe.api.dto.ticket.conversation;

import java.time.Instant;
import java.util.List;

/** One item of a ticket's conversation: a client-visible message or an internal note. */
public record ConversationEntry(String id, ConversationEntryType type, ConversationChannel channel,
                                ConversationAuthor author, String text, Instant createdAt, Instant updatedAt,
                                ConversationEmail email, List<ConversationAttachment> attachments) {

    public ConversationPosition position() {
        return new ConversationPosition(createdAt, id);
    }

    public ConversationEntry withAuthor(ConversationAuthor newAuthor) {
        return new ConversationEntry(id, type, channel, newAuthor, text, createdAt, updatedAt, email, attachments);
    }
}
