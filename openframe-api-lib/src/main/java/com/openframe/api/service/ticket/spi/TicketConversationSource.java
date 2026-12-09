package com.openframe.api.service.ticket.spi;

import com.openframe.api.dto.ticket.conversation.ConversationEntry;
import com.openframe.api.dto.ticket.conversation.ConversationPosition;

import java.util.List;

// The conversation store belongs to the conversational layer, so deployments provide it;
// without one a ticket's conversation is its notes only.
public interface TicketConversationSource {

    /** Client-visible messages of the ticket strictly after the position (null = from the start), oldest first. */
    List<ConversationEntry> messagesAfter(String ticketId, ConversationPosition after, int limit);
}
