package com.openframe.api.service.mdm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BitLockerRecoveryPasswordTest {

    private static final String ON_SCREEN = "123456-234567-345678-456789-567890-678901-789012-890123";

    @ParameterizedTest
    @ValueSource(strings = {
            ON_SCREEN,
            "123456234567345678456789567890678901789012890123",
            "123456 234567 345678 456789 567890 678901 789012 890123",
            "123456-234567 345678-456789 567890-678901 789012-890123",
            " 123456-234567-345678-456789-567890-678901-789012-890123\n"})
    void parse_keyInAnyLayoutFleetMayHold_showsItInEightGroupsOfSix(String stored) {
        // execution
        BitLockerRecoveryPassword password = BitLockerRecoveryPassword.parse(stored);

        // verifications
        assertThat(password.asOnRecoveryScreen()).isEqualTo(ON_SCREEN);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "12345-234567",
            "ABCDEF-234567-345678-456789-567890-678901-789012-890123",
            "1234567-234567-345678-456789-567890-678901-789012-89012",
            "123456--234567-345678-456789-567890-678901-789012-890123",
            "123456-234567-345678-456789-567890-678901-789012-890123-345678"})
    void parse_somethingElse_failsWithoutTheKeyInTheMessage(String stored) {
        // execution / verifications
        assertThatThrownBy(() -> BitLockerRecoveryPassword.parse(stored))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Fleet holds a recovery key that is not a BitLocker recovery password");
    }

    @Test
    void toString_hidesTheKey() {
        // setup
        BitLockerRecoveryPassword password = BitLockerRecoveryPassword.parse(ON_SCREEN);

        // execution / verifications
        assertThat(password.toString()).doesNotContain("123456");
    }

    @Test
    void equals_sameDigitsInAnotherLayout_isTheSamePassword() {
        // setup
        BitLockerRecoveryPassword dashed = BitLockerRecoveryPassword.parse(ON_SCREEN);
        BitLockerRecoveryPassword bare = BitLockerRecoveryPassword.parse("123456234567345678456789567890678901789012890123");

        // execution / verifications
        assertThat(dashed).isEqualTo(bare).hasSameHashCodeAs(bare);
    }
}
