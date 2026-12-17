package com.openframe.api.dto.ticket.conversation;

import java.util.List;

/**
 * What a conversation source found after a position. {@code readTo} is set when the source stopped reading before it
 * filled the page or reached the end: every stored message up to it was looked at, later ones were not.
 */
public record ConversationSlice(List<ConversationEntry> entries, ConversationPosition readTo) {

    public static ConversationSlice complete(List<ConversationEntry> entries) {
        return new ConversationSlice(entries, null);
    }
}
