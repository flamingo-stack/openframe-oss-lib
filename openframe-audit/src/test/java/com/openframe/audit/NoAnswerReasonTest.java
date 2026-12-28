package com.openframe.audit;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class NoAnswerReasonTest {

    @ParameterizedTest
    @CsvSource({
            "60, No answer in 1 minutes",
            "61, No answer in 2 minutes"
    })
    void after_secondsWaited_partOfAMinuteCountsAsAWholeOne(long seconds, String reason) {
        // execution
        String noAnswer = NoAnswerReason.after(seconds);

        // verifications
        assertThat(noAnswer).isEqualTo(reason);
    }
}
