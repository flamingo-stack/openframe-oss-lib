package com.openframe.data.document.notification;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationSettingGroupTest {

    @Test
    void isEnabledFor_emailToTicketMuted_onlyEmailToTicketDisabled() {
        // setup
        NotificationSettingGroup emailToTicket = NotificationSettingGroup.EMAIL_TO_TICKET;
        NotificationSettings settings = new NotificationSettings();
        settings.setMutedGroups(Set.of(emailToTicket));

        // execution
        boolean emailToTicketEnabled = NotificationSettingsPolicy.isEnabledFor(settings, emailToTicket);
        boolean ticketCreatedEnabled = NotificationSettingsPolicy.isEnabledFor(settings,
                NotificationSettingGroup.TICKET_CREATED);

        // verifications
        assertThat(emailToTicketEnabled).isFalse();
        assertThat(ticketCreatedEnabled).isTrue();
    }
}
