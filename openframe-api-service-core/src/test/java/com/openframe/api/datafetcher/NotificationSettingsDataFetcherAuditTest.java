package com.openframe.api.datafetcher;

import com.openframe.api.dto.NotificationSettingsView;
import com.openframe.api.dto.NotificationTypeSetting;
import com.openframe.api.dto.NotificationTypeSettingInput;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.NotificationSettingsService;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.function.Supplier;

import static com.openframe.data.document.notification.NotificationSettingGroup.MINGO_MESSAGES;
import static com.openframe.data.document.notification.NotificationSettingGroup.TICKET_ASSIGNED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationSettingsDataFetcherAuditTest {

    private static final AuthPrincipal TECHNICIAN =
            AuthPrincipal.builder().id("user-1").actorType(ActorType.ADMIN).build();
    private static final AuthPrincipal AGENT =
            AuthPrincipal.builder().id("machine-7").actorType(ActorType.AGENT).build();
    private static final List<NotificationTypeSettingInput> MINGO_MESSAGES_MUTED = List.of(
            new NotificationTypeSettingInput(TICKET_ASSIGNED, true),
            new NotificationTypeSettingInput(MINGO_MESSAGES, false));

    @Mock private NotificationSettingsService service;
    @Mock private ApiServiceAudit apiServiceAudit;
    @Captor private ArgumentCaptor<Supplier<NotificationSettingsView>> currentCaptor;
    @Captor private ArgumentCaptor<Supplier<NotificationSettingsView>> updateCaptor;
    @InjectMocks private NotificationSettingsDataFetcher fetcher;

    @Test
    void updateNotificationSettings_masterSwitchTurnedOff_recordsOnlyTheSwitch() {
        NotificationSettingsView before = settings(true, false);
        NotificationSettingsView after = settings(false, false);

        List<NotificationSettingsView> views = viewsOfSave(before, after);

        assertThat(views).containsExactly(before, after);
    }

    @Test
    void updateNotificationSettings_groupUnticked_recordsOnlyTheMutedGroupsByName() {
        NotificationSettingsView before = settings(true, true);
        NotificationSettingsView after = settings(true, false);

        List<NotificationSettingsView> views = viewsOfSave(before, after);

        assertThat(views).containsExactly(before, after);
    }

    @Test
    void updateNotificationSettings_refused_keepsTheAskedSwitchAndMutedGroups() {
        refusedSave(MINGO_MESSAGES_MUTED);

        verify(apiServiceAudit).updateNotificationSettings(eq("machine-7"), eq(false), eq(MINGO_MESSAGES_MUTED),
                any(), any());
    }

    @Test
    void updateNotificationSettings_refusedWithoutTypeSettings_keepsTheAskedSwitch() {
        refusedSave(null);

        verify(apiServiceAudit).updateNotificationSettings(eq("machine-7"), eq(false), isNull(), any(), any());
    }

    private List<NotificationSettingsView> viewsOfSave(NotificationSettingsView before,
                                                       NotificationSettingsView after) {
        when(service.get("user-1")).thenReturn(before);
        when(service.update("user-1", after.isEnabled(), MINGO_MESSAGES_MUTED)).thenReturn(after);

        fetcher.updateNotificationSettings(after.isEnabled(), MINGO_MESSAGES_MUTED, TECHNICIAN);

        verify(apiServiceAudit).updateNotificationSettings(eq("user-1"), eq(after.isEnabled()),
                eq(MINGO_MESSAGES_MUTED), currentCaptor.capture(), updateCaptor.capture());
        return List.of(currentCaptor.getValue().get(), updateCaptor.getValue().get());
    }

    private void refusedSave(List<NotificationTypeSettingInput> typeSettings) {
        when(apiServiceAudit.updateNotificationSettings(any(), any(), any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<NotificationSettingsView>>getArgument(4).get());

        assertThatThrownBy(() -> fetcher.updateNotificationSettings(false, typeSettings, AGENT))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("This operation is available to users only, not agents");
    }

    private static NotificationSettingsView settings(boolean enabled, boolean mingoMessagesOn) {
        return new NotificationSettingsView(enabled, List.of(
                new NotificationTypeSetting(TICKET_ASSIGNED, "Ticket assigned", true),
                new NotificationTypeSetting(MINGO_MESSAGES, "New messages from Mingo", mingoMessagesOn)));
    }
}
