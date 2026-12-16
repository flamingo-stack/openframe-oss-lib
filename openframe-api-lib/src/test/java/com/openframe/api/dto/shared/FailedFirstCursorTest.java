package com.openframe.api.dto.shared;

import com.openframe.data.document.device.DiskEncryptionState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class FailedFirstCursorTest {

    @Test
    void failed_isReadBackInTheFailedGroup() {
        // execution
        String position = FailedFirstCursor.failed("pc-1");

        // verifications
        assertThat(FailedFirstCursor.isValid(position)).isTrue();
        assertThat(FailedFirstCursor.afterFailed(position)).isEqualTo("pc-1");
        assertThat(FailedFirstCursor.afterOther(position)).isEmpty();
        assertThat(FailedFirstCursor.isPastFailed(position)).isFalse();
    }

    @Test
    void other_isReadBackPastTheFailedGroup() {
        // execution
        String position = FailedFirstCursor.other("pc-2");

        // verifications
        assertThat(FailedFirstCursor.isValid(position)).isTrue();
        assertThat(FailedFirstCursor.afterOther(position)).isEqualTo("pc-2");
        assertThat(FailedFirstCursor.afterFailed(position)).isEmpty();
        assertThat(FailedFirstCursor.isPastFailed(position)).isTrue();
    }

    @Test
    void isPastFailed_noPosition_startsWithTheFailedGroup() {
        // execution / verifications
        assertThat(FailedFirstCursor.isPastFailed(null)).isFalse();
        assertThat(FailedFirstCursor.afterFailed(null)).isEmpty();
        assertThat(FailedFirstCursor.afterOther(null)).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"0:", "1:", "1: ", "2:pc-1", "pc-1"})
    void isValid_unknownGroupOrNoMachine_refused(String position) {
        // execution / verifications
        assertThat(FailedFirstCursor.isValid(position)).isFalse();
    }

    @Test
    void of_stateEqualToTheFailedOne_landsInTheFailedGroup() {
        // execution
        String failed = FailedFirstCursor.of("pc-1", DiskEncryptionState.FAILED, DiskEncryptionState.FAILED);
        String other = FailedFirstCursor.of("pc-2", DiskEncryptionState.ENCRYPTED, DiskEncryptionState.FAILED);

        // verifications
        assertThat(failed).isEqualTo(FailedFirstCursor.failed("pc-1"));
        assertThat(other).isEqualTo(FailedFirstCursor.other("pc-2"));
    }
}
