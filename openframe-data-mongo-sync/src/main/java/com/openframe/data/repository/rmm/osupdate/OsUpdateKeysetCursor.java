package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import lombok.Value;

import java.time.Instant;

import static org.apache.commons.lang3.StringUtils.isBlank;

// The full sort key of a page's last row: its time, then the key that orders rows of the same time.
@Value
public class OsUpdateKeysetCursor {

    private static final String SEPARATOR = "|";

    // Null = the row has no time: it sorts after every row that has one.
    Instant instant;
    String key;

    public static String encode(Instant instant, String key) {
        String millis = instant == null ? "" : String.valueOf(instant.toEpochMilli());
        return millis + SEPARATOR + key;
    }

    public static OsUpdateKeysetCursor parse(String cursor) {
        OsUpdateKeysetCursor keysetCursor = parseWithOptionalInstant(cursor);
        if (keysetCursor.getInstant() == null) {
            throw new BadRequestException("Invalid OS update cursor (no time): " + cursor);
        }
        return keysetCursor;
    }

    public static OsUpdateKeysetCursor parseWithOptionalInstant(String cursor) {
        int separator = cursor.indexOf(SEPARATOR);
        if (separator < 0) {
            throw new BadRequestException("Invalid OS update cursor (no separator): " + cursor);
        }
        String millis = cursor.substring(0, separator);
        String key = cursor.substring(separator + 1);
        if (isBlank(key)) {
            throw new BadRequestException("Invalid OS update cursor (no key): " + cursor);
        }
        Instant instant = millis.isEmpty() ? null : parseInstant(millis);
        return new OsUpdateKeysetCursor(instant, key);
    }

    private static Instant parseInstant(String millis) {
        try {
            return Instant.ofEpochMilli(Long.parseLong(millis));
        } catch (NumberFormatException unparseable) {
            throw new BadRequestException("Unparseable epoch millis in OS update cursor: " + millis);
        }
    }
}
