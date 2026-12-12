package com.openframe.stream.mapping;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class FleetActivityTypeMappingTest {

    @ParameterizedTest
    @CsvSource({
            "wiped_host, Requested host wipe",
            "completed_wipe, Wiped host",
            "failed_wipe, Host wipe failed"
    })
    void getMessage_wipeActivity_readableMessage(String activityType, String expectedMessage) {
        assertThat(FleetActivityTypeMapping.getMessage(activityType)).contains(expectedMessage);
    }

    @ParameterizedTest
    @CsvSource({
            "locked_host, Requested host lock",
            "completed_lock, Locked host",
            "failed_lock, Host lock failed",
            "unlocked_host, Unlocked host",
            "failed_unlock, Host unlock failed"
    })
    void getMessage_lockActivity_readableMessage(String activityType, String expectedMessage) {
        assertThat(FleetActivityTypeMapping.getMessage(activityType)).contains(expectedMessage);
    }
}
