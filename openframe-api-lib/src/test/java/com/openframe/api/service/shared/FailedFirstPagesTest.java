package com.openframe.api.service.shared;

import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.FailedFirstCursor;
import com.openframe.core.exception.BadRequestException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FailedFirstPagesTest {

    private static final String INVALID = "Invalid cursor";

    private final List<String> reads = new ArrayList<>();

    @Test
    void read_fromStart_failedPcsFirstThenTheOthersUpToTheSize() {
        // execution
        List<String> rows = FailedFirstPages.read("", 3, group("failed", "f-1"), group("other", "o-1", "o-2"));

        // verifications
        assertThat(rows).containsExactly("f-1", "o-1", "o-2");
        assertThat(reads).containsExactly("failed after '' size 3", "other after '' size 2");
    }

    @Test
    void read_failedPcsFillThePage_othersNotRead() {
        // execution
        List<String> rows = FailedFirstPages.read(null, 2, group("failed", "f-1", "f-2"), group("other", "o-1"));

        // verifications
        assertThat(rows).containsExactly("f-1", "f-2");
        assertThat(reads).containsExactly("failed after '' size 2");
    }

    @Test
    void read_positionInTheFailedGroup_continuesItThenStartsTheOthers() {
        // execution
        FailedFirstPages.read("0:f-1", 2, group("failed"), group("other", "o-1"));

        // verifications
        assertThat(reads).containsExactly("failed after 'f-1' size 2", "other after '' size 2");
    }

    @Test
    void read_positionInTheOtherGroup_skipsTheFailedPcs() {
        // execution
        List<String> rows = FailedFirstPages.read("1:o-1", 2, group("failed", "f-1"), group("other", "o-2"));

        // verifications
        assertThat(rows).containsExactly("o-2");
        assertThat(reads).containsExactly("other after 'o-1' size 2");
    }

    @Test
    void position_noCursor_fromStart() {
        // execution / verifications
        assertThat(FailedFirstPages.position(null, INVALID)).isEmpty();
    }

    @Test
    void position_cursorOfAPc_decodedPosition() {
        // setup
        String after = FailedFirstPages.cursor(FailedFirstCursor.failed("pc-1"));

        // execution / verifications
        assertThat(after).isEqualTo(CursorCodec.encode("0:pc-1"));
        assertThat(FailedFirstPages.position(after, INVALID)).isEqualTo("0:pc-1");
        assertThat(FailedFirstPages.cursor(FailedFirstCursor.other("pc-2"))).isEqualTo(CursorCodec.encode("1:pc-2"));
    }

    @Test
    void position_notAFailedFirstCursor_refusedWithTheGivenMessage() {
        // setup
        String foreign = CursorCodec.encode("pc-1");

        // execution / verifications
        assertThatThrownBy(() -> FailedFirstPages.position(foreign, INVALID))
                .isInstanceOf(BadRequestException.class).hasMessage(INVALID);
        assertThatThrownBy(() -> FailedFirstPages.position("not base64 !", INVALID))
                .isInstanceOf(BadRequestException.class).hasMessage(INVALID);
    }

    @Test
    void requireValid_rawPosition_returnedOrRefused() {
        // execution / verifications
        assertThat(FailedFirstPages.requireValid("1:pc-1", INVALID)).isEqualTo("1:pc-1");
        assertThatThrownBy(() -> FailedFirstPages.requireValid("pc-1", INVALID))
                .isInstanceOf(BadRequestException.class).hasMessage(INVALID);
    }

    @Test
    void pageSize_noSize_theDefault() {
        // execution / verifications
        assertThat(FailedFirstPages.pageSize(null, 25, "devices")).isEqualTo(25);
        assertThat(FailedFirstPages.pageSize(1, 25, "devices")).isEqualTo(1);
        assertThat(FailedFirstPages.pageSize(100, 25, "devices")).isEqualTo(100);
    }

    @Test
    void pageSize_outsideTheRange_refusedNamingTheRows() {
        // execution / verifications
        assertThatThrownBy(() -> FailedFirstPages.pageSize(0, 25, "devices"))
                .isInstanceOf(BadRequestException.class).hasMessage("Request between 1 and 100 devices");
        assertThatThrownBy(() -> FailedFirstPages.pageSize(101, 25, "profile devices"))
                .isInstanceOf(BadRequestException.class).hasMessage("Request between 1 and 100 profile devices");
    }

    private FailedFirstPages.Group<String> group(String name, String... rows) {
        return (afterMachineId, size) -> {
            reads.add(name + " after '" + afterMachineId + "' size " + size);
            return List.of(rows).subList(0, Math.min(size, rows.length));
        };
    }
}
