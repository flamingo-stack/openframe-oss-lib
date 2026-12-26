package com.openframe.data.model.enums;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UnifiedEventTypeSetupReminderTest {

    private static final String SETUP_REMINDER_SENT = "IDENTITY_CLIENT_SETUP_REMINDER_SENT";

    @Test
    void valueOf_setupReminderSent_infoWithItsSummary() {
        // setup

        // execution
        UnifiedEventType type = UnifiedEventType.valueOf(SETUP_REMINDER_SENT);

        // verifications
        assertThat(type)
                .returns(Severity.INFO, UnifiedEventType::getSeverity)
                .returns("Setup reminder sent", UnifiedEventType::getSummary);
    }
}
