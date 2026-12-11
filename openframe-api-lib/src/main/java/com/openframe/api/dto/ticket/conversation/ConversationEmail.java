package com.openframe.api.dto.ticket.conversation;

import java.util.List;

public record ConversationEmail(String direction, String from, List<String> to, List<String> cc,
                                String subject, String deliveryState, boolean automatic) {
}
