package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import lombok.Value;

import java.time.Instant;
import java.util.function.Function;

import static org.apache.commons.lang3.StringUtils.isBlank;

// The full sort key of a page's last row: its value in the sort field, then the key that orders rows of the same
// value.
@Value
public class OsUpdateKeysetCursor {

    private static final String SEPARATOR = "|";

    // An Instant or a Double, as the sort field holds. Null = the row has no value: it sorts after every row that
    // has one.
    Object value;
    String key;

    // value: an Instant, a Double or null.
    public static String encode(Object value, String key) {
        String encodedValue = switch (value) {
            case null -> "";
            case Instant instant -> String.valueOf(instant.toEpochMilli());
            default -> String.valueOf(value);
        };
        return encodedValue + SEPARATOR + key;
    }

    public static OsUpdateKeysetCursor parse(String cursor) {
        OsUpdateKeysetCursor keysetCursor = parseWithOptionalInstant(cursor);
        if (keysetCursor.getValue() == null) {
            throw new BadRequestException("Invalid OS update cursor (no time): " + cursor);
        }
        return keysetCursor;
    }

    public static OsUpdateKeysetCursor parseWithOptionalInstant(String cursor) {
        return parse(cursor, OsUpdateKeysetCursor::parseInstant);
    }

    public static OsUpdateKeysetCursor parseWithOptionalNumber(String cursor) {
        return parse(cursor, OsUpdateKeysetCursor::parseNumber);
    }

    private static OsUpdateKeysetCursor parse(String cursor, Function<String, Object> valueParser) {
        int separator = cursor.indexOf(SEPARATOR);
        if (separator < 0) {
            throw new BadRequestException("Invalid OS update cursor (no separator): " + cursor);
        }
        String encodedValue = cursor.substring(0, separator);
        String key = cursor.substring(separator + 1);
        if (isBlank(key)) {
            throw new BadRequestException("Invalid OS update cursor (no key): " + cursor);
        }
        Object value = encodedValue.isEmpty() ? null : valueParser.apply(encodedValue);
        return new OsUpdateKeysetCursor(value, key);
    }

    private static Instant parseInstant(String millis) {
        try {
            return Instant.ofEpochMilli(Long.parseLong(millis));
        } catch (NumberFormatException unparseable) {
            throw new BadRequestException("Unparseable epoch millis in OS update cursor: " + millis);
        }
    }

    private static Double parseNumber(String number) {
        try {
            return Double.valueOf(number);
        } catch (NumberFormatException unparseable) {
            throw new BadRequestException("Unparseable number in OS update cursor: " + number);
        }
    }
}
