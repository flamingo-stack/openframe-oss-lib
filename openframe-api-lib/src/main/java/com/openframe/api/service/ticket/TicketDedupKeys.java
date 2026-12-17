package com.openframe.api.service.ticket;

import lombok.experimental.UtilityClass;
import org.springframework.util.StringUtils;

/** An alert dedup key as stored and looked up: trimmed, case kept, blank as none. */
@UtilityClass
class TicketDedupKeys {

    static String normalize(String dedupKey) {
        return StringUtils.hasText(dedupKey) ? dedupKey.trim() : null;
    }
}
