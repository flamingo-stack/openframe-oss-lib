package com.openframe.api.datafetcher;

import com.openframe.api.dto.NotificationSettingsView;
import com.openframe.api.dto.NotificationTypeSettingInput;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.NotificationSettingsService;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.notification.NotificationSettingGroup;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationSettingsDataFetcherTest {

    private NotificationSettingsService service;
    private ApiServiceAudit apiServiceAudit;
    private NotificationSettingsDataFetcher fetcher;

    @BeforeEach
    void setUp() {
        service = mock(NotificationSettingsService.class);
        apiServiceAudit = mock(ApiServiceAudit.class);
        fetcher = new NotificationSettingsDataFetcher(service, apiServiceAudit);
    }

    @Test
    @DisplayName("notificationSettings delegates to the service for the authenticated user")
    void query_delegates_with_the_principal_id() {
        NotificationSettingsView view = view(true);
        when(service.get("user-1")).thenReturn(view);

        assertThat(fetcher.notificationSettings(principal("user-1"))).isSameAs(view);
        verify(service).get("user-1");
    }

    @Test
    @DisplayName("updateNotificationSettings hands the full argument set to the service for the authenticated user")
    void update_delegates_with_the_principal_id() {
        List<NotificationTypeSettingInput> typeSettings =
                List.of(new NotificationTypeSettingInput(NotificationSettingGroup.MINGO_MESSAGES, false));
        runsTheUpdate();
        when(service.update("user-1", false, typeSettings)).thenReturn(view(false));

        assertThat(fetcher.updateNotificationSettings(false, typeSettings, principal("user-1")).isEnabled())
                .isFalse();
        verify(service).update("user-1", false, typeSettings);
    }

    @Test
    @DisplayName("Given an AGENT principal, when it reads or writes settings, then it is rejected before the service — settings belong to a person, not a machine")
    void agent_principal_is_rejected() {
        AuthPrincipal agent = AuthPrincipal.builder().id("machine-7").actorType(ActorType.AGENT).build();
        runsTheUpdate();

        assertThatThrownBy(() -> fetcher.notificationSettings(agent)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> fetcher.updateNotificationSettings(false, null, agent))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(service);
    }

    private void runsTheUpdate() {
        when(apiServiceAudit.updateNotificationSettings(any(), any(), any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<NotificationSettingsView>>getArgument(4).get());
    }

    private static NotificationSettingsView view(boolean enabled) {
        return new NotificationSettingsView(enabled, List.of());
    }

    private static AuthPrincipal principal(String userId) {
        return AuthPrincipal.builder().id(userId).actorType(ActorType.ADMIN).build();
    }
}
