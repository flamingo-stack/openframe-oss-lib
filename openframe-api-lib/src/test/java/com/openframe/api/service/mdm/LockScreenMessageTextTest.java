package com.openframe.api.service.mdm;

import com.openframe.core.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LockScreenMessageTextTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\n"})
    void of_blank_meansTheDefault(String message) {
        // execution / verifications
        assertThat(LockScreenMessageText.of(message)).isEmpty();
    }

    @Test
    void of_windowsLineBreaks_turnIntoOneCharacterEach() {
        // execution
        String text = LockScreenMessageText.of("Call IT\r\n+1 555 0142").orElseThrow();

        // verifications
        assertThat(text).isEqualTo("Call IT\n+1 555 0142");
    }

    @Test
    void of_maxLengthCountedInCodePoints_isKept() {
        // setup
        String emojis = "🔒".repeat(LockScreenMessageText.MAX_LENGTH);

        // execution / verifications
        assertThat(LockScreenMessageText.of(emojis)).contains(emojis);
    }

    @Test
    void of_maxLengthWithWindowsLineBreaks_isKept() {
        // setup
        String lines = "a\r\n".repeat(LockScreenMessageText.MAX_LENGTH / 2);

        // execution / verifications
        assertThat(LockScreenMessageText.of(lines).orElseThrow()).hasSize(LockScreenMessageText.MAX_LENGTH);
    }

    @Test
    void of_overMaxLength_isRefused() {
        // setup
        String tooLong = "x".repeat(LockScreenMessageText.MAX_LENGTH + 1);

        // execution / verifications
        assertThatThrownBy(() -> LockScreenMessageText.of(tooLong)).isInstanceOf(BadRequestException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Call\tIT", "Call\rIT", "Call\u0000IT", "Call\u0085IT", "Call\uD83DIT"})
    void of_controlCharacterOrBrokenText_isRefused(String message) {
        // execution / verifications
        assertThatThrownBy(() -> LockScreenMessageText.of(message)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void of_nonAsciiText_isKept() {
        // execution / verifications
        assertThat(LockScreenMessageText.of("Зателефонуйте в IT")).contains("Зателефонуйте в IT");
    }

    @Test
    void of_characterBeyondTheBasicPlane_isKept() {
        // setup
        String musicalSymbol = new String(Character.toChars(0x1D800));

        // execution, verifications
        assertThat(LockScreenMessageText.of("Call IT " + musicalSymbol)).contains("Call IT " + musicalSymbol);
    }
}
