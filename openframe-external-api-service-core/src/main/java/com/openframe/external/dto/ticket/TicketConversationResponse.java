package com.openframe.external.dto.ticket;

import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.ticket.conversation.ConversationEntry;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "A page of a ticket's conversation: client-visible messages and internal notes, oldest first")
public record TicketConversationResponse(
        @Schema(description = "Entries on the current page, oldest first") List<ConversationEntry> items,
        @Schema(description = "Pagination information (pass endCursor as cursor for the next page)") PageInfo pageInfo) {
}
