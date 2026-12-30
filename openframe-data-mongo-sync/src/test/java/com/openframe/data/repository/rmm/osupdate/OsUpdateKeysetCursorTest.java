package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OsUpdateKeysetCursorTest {

    private static final Instant INSTANT = Instant.parse("2026-11-20T09:14:02.481Z");
    private static final String KEY = "machine-1";
    private static final String CURSOR = INSTANT.toEpochMilli() + "|" + KEY;

    @Test
    void encode_instantAndKey_epochMillisThenTheKey() {
        // setup

        // execution
        String cursor = OsUpdateKeysetCursor.encode(INSTANT, KEY);

        // verifications
        assertThat(cursor).isEqualTo(CURSOR);
    }

    @Test
    void parse_encodedCursor_sameInstantAndKey() {
        // setup

        // execution
        OsUpdateKeysetCursor keysetCursor = OsUpdateKeysetCursor.parse(CURSOR);

        // verifications
        assertThat(keysetCursor)
                .extracting(OsUpdateKeysetCursor::getValue, OsUpdateKeysetCursor::getKey)
                .containsExactly(INSTANT, KEY);
    }

    @Test
    void parse_keyWithTheSeparatorInside_keyIsEverythingAfterTheFirstSeparator() {
        // setup
        String cursor = INSTANT.toEpochMilli() + "|machine|1";

        // execution
        OsUpdateKeysetCursor keysetCursor = OsUpdateKeysetCursor.parse(cursor);

        // verifications
        assertThat(keysetCursor.getKey()).isEqualTo("machine|1");
    }

    @ParameterizedTest
    @CsvSource({
            "1795142470000,              no separator",
            "1795142470000|,             no key",
            "'1795142470000| ',          no key",
            "yesterday|machine-1,        Unparseable epoch millis",
            "|machine-1,                 no time"
    })
    void parse_cursorOfAnotherShape_throwsBadRequest(String cursor, String expectedMessage) {
        // setup

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class, () -> OsUpdateKeysetCursor.parse(cursor));

        // verifications
        assertThat(ex.getMessage()).contains(expectedMessage);
    }

    @Test
    void encode_noInstant_nothingBeforeTheSeparator() {
        // setup

        // execution
        String cursor = OsUpdateKeysetCursor.encode(null, KEY);

        // verifications
        assertThat(cursor).isEqualTo("|" + KEY);
    }

    @Test
    void parseWithOptionalInstant_cursorWithoutATime_keyAndNoInstant() {
        // setup

        // execution
        OsUpdateKeysetCursor keysetCursor = OsUpdateKeysetCursor.parseWithOptionalInstant("|" + KEY);

        // verifications
        assertThat(keysetCursor)
                .extracting(OsUpdateKeysetCursor::getValue, OsUpdateKeysetCursor::getKey)
                .containsExactly(null, KEY);
    }

    @Test
    void parseWithOptionalInstant_cursorWithATime_sameInstantAndKey() {
        // setup

        // execution
        OsUpdateKeysetCursor keysetCursor = OsUpdateKeysetCursor.parseWithOptionalInstant(CURSOR);

        // verifications
        assertThat(keysetCursor)
                .extracting(OsUpdateKeysetCursor::getValue, OsUpdateKeysetCursor::getKey)
                .containsExactly(INSTANT, KEY);
    }

    @ParameterizedTest
    @CsvSource({
            "1795142470000,              no separator",
            "'| ',                       no key",
            "yesterday|machine-1,        Unparseable epoch millis"
    })
    void parseWithOptionalInstant_cursorOfAnotherShape_throwsBadRequest(String cursor, String expectedMessage) {
        // setup

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> OsUpdateKeysetCursor.parseWithOptionalInstant(cursor));

        // verifications
        assertThat(ex.getMessage()).contains(expectedMessage);
    }

    @Test
    void parseWithOptionalNumber_cursorOfAnEncodedScore_sameScoreAndKey() {
        // setup
        String cursor = OsUpdateKeysetCursor.encode(3.75, KEY);

        // execution
        OsUpdateKeysetCursor keysetCursor = OsUpdateKeysetCursor.parseWithOptionalNumber(cursor);

        // verifications
        assertThat(keysetCursor)
                .extracting(OsUpdateKeysetCursor::getValue, OsUpdateKeysetCursor::getKey)
                .containsExactly(3.75, KEY);
    }

    @Test
    void parseWithOptionalNumber_cursorWithoutAScore_keyAndNoValue() {
        // setup

        // execution
        OsUpdateKeysetCursor keysetCursor = OsUpdateKeysetCursor.parseWithOptionalNumber("|" + KEY);

        // verifications
        assertThat(keysetCursor)
                .extracting(OsUpdateKeysetCursor::getValue, OsUpdateKeysetCursor::getKey)
                .containsExactly(null, KEY);
    }

    @ParameterizedTest
    @CsvSource({
            "3.5,                        no separator",
            "'3.5| ',                    no key",
            "high|machine-1,             Unparseable number"
    })
    void parseWithOptionalNumber_cursorOfAnotherShape_throwsBadRequest(String cursor, String expectedMessage) {
        // setup

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> OsUpdateKeysetCursor.parseWithOptionalNumber(cursor));

        // verifications
        assertThat(ex.getMessage()).contains(expectedMessage);
    }
}
