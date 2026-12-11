package com.openframe.api.dto.ticket.conversation;

/** Who wrote an entry; the id is a user id, a machine id or an email address depending on the role. */
public record ConversationAuthor(ConversationAuthorRole role, String id, String name) {

    public ConversationAuthor withName(String newName) {
        return new ConversationAuthor(role, id, newName);
    }
}
