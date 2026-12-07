package com.openframe.data.document.notification;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationSettingGroupTest {

    @Test
    void emailToTicketGroup_hasItsCheckboxLabel() {
        // execution
        NotificationSettingGroup group = NotificationSettingGroup.valueOf("EMAIL_TO_TICKET");

        // verifications
        assertThat(group.getLabel()).isEqualTo("Email to ticket");
    }

    @Test
    void emailToTicketGroup_mutedMutesOnlyItself() {
        // setup
        NotificationSettingGroup emailToTicket = NotificationSettingGroup.valueOf("EMAIL_TO_TICKET");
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
