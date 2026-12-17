package com.openframe.data.document.ticket;

import lombok.experimental.UtilityClass;

/** The digest of an alert's title and description, compared to tell a changed repeat from an unchanged one. */
@UtilityClass
public class TicketRepeatDigest {

    public static String of(String title, String description) {
        throw new UnsupportedOperationException("not implemented");
    }
}
