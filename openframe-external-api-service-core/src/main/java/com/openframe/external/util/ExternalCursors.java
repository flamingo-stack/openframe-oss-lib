package com.openframe.external.util;

import com.openframe.api.dto.ticket.conversation.ConversationPosition;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.core.exception.BadRequestException;
import org.bson.types.ObjectId;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * Cursor validation for the external API: a corrupted cursor must fail loudly with 400 instead of
 * silently answering with page one (a client restarting its pagination forever would never notice).
 */
public final class ExternalCursors {

    private static final String POSITION_SEPARATOR = "|";

    private ExternalCursors() {
    }

    /** Decodes an opaque base64 cursor; null/blank means "first page", anything undecodable is a 400. */
    public static String decodeBase64(String cursor) {
        if (cursor == null || cursor.trim().isEmpty()) {
            return null;
        }
        String decoded = CursorCodec.decode(cursor);
        if (decoded == null) {
            throw new BadRequestException("Invalid cursor: " + cursor);
        }
        return decoded;
    }

    /** Opaque cursor of a position in a ticket's conversation: creation time and entry id. */
    public static String encodeConversation(ConversationPosition position) {
        return CursorCodec.encode(position.createdAt() + POSITION_SEPARATOR + position.id());
    }

    /** Null/blank means "from the start"; anything that is not a position written by encodeConversation is a 400. */
    public static ConversationPosition decodeConversation(String cursor) {
        String raw = decodeBase64(cursor);
        if (raw == null) {
            return null;
        }
        int separator = raw.indexOf(POSITION_SEPARATOR);
        if (!hasBothParts(raw, separator)) {
            throw new BadRequestException("Invalid cursor: " + cursor);
        }
        try {
            return new ConversationPosition(Instant.parse(raw.substring(0, separator)), raw.substring(separator + 1));
        } catch (DateTimeParseException e) {
            throw new BadRequestException("Invalid cursor: " + cursor);
        }
    }

    private static boolean hasBothParts(String raw, int separator) {
        return separator > 0 && separator < raw.length() - 1;
    }

    /** Ticket cursors are raw ticket ids (ObjectId hex); anything else is a 400. */
    public static String requireTicketCursor(String cursor) {
        if (cursor == null || cursor.trim().isEmpty()) {
            return null;
        }
        if (!ObjectId.isValid(cursor)) {
            throw new BadRequestException("Invalid cursor: " + cursor);
        }
        return cursor;
    }
}
