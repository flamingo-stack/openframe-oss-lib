package com.openframe.api.dto.audit;

import com.openframe.core.exception.InvalidCursorException;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.cursor.KeysetCursor;
import org.springframework.data.domain.Sort;

public final class AuditEventCursors {

    private static final String SORT_FIELD = "occurredAt";
    private static final Sort.Direction SORT_DIRECTION = Sort.Direction.DESC;

    private AuditEventCursors() {
    }

    public static String encode(AuditEventSummary event) {
        return KeysetCursor.ofInstant(SORT_FIELD, SORT_DIRECTION, event.getOccurredAt(), event.getEventId()).encode();
    }

    public static KeysetCursor parse(String decodedCursor) {
        return switch (KeysetCursor.parseDecoded(decodedCursor)) {
            case CursorPosition.None _ -> null;
            case KeysetCursor keyset when !keyset.hasNullValue() -> {
                keyset.requireSort(SORT_FIELD, SORT_DIRECTION);
                yield keyset;
            }
            default -> throw new InvalidCursorException();
        };
    }
}
