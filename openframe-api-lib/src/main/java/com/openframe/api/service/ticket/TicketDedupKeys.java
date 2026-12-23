package com.openframe.api.service.ticket;

import lombok.experimental.UtilityClass;

/** An alert dedup key as stored and looked up: stripped of Java whitespace, case kept, blank as none. */
@UtilityClass
class TicketDedupKeys {

    static String normalize(String dedupKey) {
        String stripped = dedupKey == null ? "" : dedupKey.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
