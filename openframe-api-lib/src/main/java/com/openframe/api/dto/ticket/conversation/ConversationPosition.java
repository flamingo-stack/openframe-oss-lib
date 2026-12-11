package com.openframe.api.dto.ticket.conversation;

import java.time.Instant;
import java.util.Comparator;

/** A point in a ticket's timeline: entries are ordered by creation time, then by id. */
public record ConversationPosition(Instant createdAt, String id) implements Comparable<ConversationPosition> {

    private static final Comparator<ConversationPosition> ORDER =
            Comparator.comparing(ConversationPosition::createdAt).thenComparing(ConversationPosition::id);

    @Override
    public int compareTo(ConversationPosition other) {
        return ORDER.compare(this, other);
    }
}
