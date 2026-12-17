package com.openframe.api.dto.audit;

import com.openframe.core.exception.InvalidCursorException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditEventCursorsTest {

    @ParameterizedTest
    @ValueSource(strings = {"k1|eventTimestamp|DESC|1000|x", "k1|occurredAt|ASC|1000|x", "k1|occurredAt|DESC||x",
            "6b06edbba47037bc742dec95"})
    void parse_cursorNotOfThisList_isRefused(String decodedCursor) {
        assertThatThrownBy(() -> AuditEventCursors.parse(decodedCursor))
                .isInstanceOf(InvalidCursorException.class)
                .hasMessage("Invalid cursor");
    }
}
