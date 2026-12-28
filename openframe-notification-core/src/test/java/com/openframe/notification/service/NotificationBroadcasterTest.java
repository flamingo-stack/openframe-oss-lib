package com.openframe.notification.service;

import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.NotificationSeverity;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.document.notification.NotificationSettingGroup;
import com.openframe.data.document.notification.NotificationSettings;
import com.openframe.data.nats.publisher.NotificationNatsPublisher;
import com.openframe.data.repository.notification.NotificationRepository;
import com.openframe.data.repository.notification.NotificationSettingsRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.notification.spec.Audience;
import com.openframe.notification.spec.AudienceResolver;
import com.openframe.notification.readstate.NotificationReadStateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationBroadcasterTest {

    private enum TestType implements com.openframe.notification.spec.NotificationType { TICKET_ASSIGNED }

    private NotificationRepository notificationRepository;
    private NotificationReadStateService readStateService;
    private NotificationNatsPublisher natsPublisher;
    private NotificationChannelDispatcher channelDispatcher;
    private NotificationSettingsRepository settingsRepository;
    private AudienceResolver audienceResolver;
    private NotificationBroadcaster broadcaster;

    @BeforeEach
    void setUp() {
        notificationRepository = mock(NotificationRepository.class);
        readStateService = mock(NotificationReadStateService.class);
        natsPublisher = mock(NotificationNatsPublisher.class);
        channelDispatcher = mock(NotificationChannelDispatcher.class);
        settingsRepository = mock(NotificationSettingsRepository.class);
        audienceResolver = new AudienceResolver(mock(UserRepository.class));
        broadcaster = newBroadcaster(Optional.of(natsPublisher), true);
        when(notificationRepository.save(any(Notification.class))).thenAnswer(inv -> {
            Notification arg = inv.getArgument(0);
            arg.setId("notif-id-1");
            return arg;
        });
    }

    @Test
    void transactionalBroadcastRejectsMissingTransactionBeforeWriting() {
        NotificationCommand cmd = command("Incident resolved", NotificationCategory.INSIGHTS)
                .audience(Audience.users("admin-1"))
                .build();

        assertThatThrownBy(() -> broadcaster.broadcastInTransaction(cmd))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(notificationRepository, readStateService, natsPublisher, channelDispatcher);
    }

    @Test
    @DisplayName("Given a command about customer A, when broadcast is called, then the read_state rows are created with A as their customer")
    void customers_of_the_audience_are_stored_on_the_rows() {
        NotificationCommand cmd = command("Ticket updated", NotificationCategory.TICKETS)
                .audience(Audience.users("admin-1").forCustomer("org-a"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService).createForAudience(any(Notification.class), any(), eq(RecipientType.USER),
                eq(Set.of("admin-1")), eq(Set.of("org-a")));
    }

    @Test
    @DisplayName("Given a command with only adminAudience, when broadcast is called, then a Notification is persisted, USER read_state rows are created for each admin, and publishToUser fires per admin — no machine-side calls")
    void admin_only_command_fans_out_to_admin_path() {
        NotificationCommand cmd = command("Approval required", NotificationCategory.MINGO)
                .audience(Audience.users("admin-1", "admin-2"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService, times(1)).createForAudience(
                argThat(notificationWith("notif-id-1", NotificationCategory.MINGO)), any(), eq(RecipientType.USER), eq(Set.of("admin-1", "admin-2")), any());
        verify(readStateService, never()).createForAudience(
                any(Notification.class), any(), eq(RecipientType.MACHINE), any(), any());
        verify(natsPublisher).publishToUser(eq("admin-1"), any(Notification.class), eq(NotificationCategory.MINGO));
        verify(natsPublisher).publishToUser(eq("admin-2"), any(Notification.class), eq(NotificationCategory.MINGO));
        verify(natsPublisher, never()).publishToMachine(anyString(), any(Notification.class), any(NotificationCategory.class));
    }

    @Test
    @DisplayName("Given a spec-driven command, when broadcast is called, then type, attributes and applePushCategory land on the stored document")
    void spec_fields_ride_into_the_stored_document() {
        NotificationCommand cmd = command("Ticket #1 assigned", NotificationCategory.TICKETS)
                .attributes(Map.of("ticketId", "t-1", "assigneeUserId", "u-9"))
                .applePushCategory("APPROVAL_REQUEST")
                .audience(Audience.users("admin-1"))
                .build();

        broadcaster.broadcast(cmd);

        ArgumentCaptor<Notification> stored = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(stored.capture());
        assertThat(stored.getValue().getType()).isEqualTo("TICKET_ASSIGNED");
        assertThat(stored.getValue().getAttributes())
                .containsEntry("ticketId", "t-1")
                .containsEntry("assigneeUserId", "u-9");
        assertThat(stored.getValue().getApplePushCategory()).isEqualTo("APPROVAL_REQUEST");
    }

    @Test
    @DisplayName("Given a declaration that resolves to nobody, when broadcast is called, then nothing is persisted or published")
    void empty_resolution_skips_broadcast() {
        NotificationCommand cmd = command("Nobody home", NotificationCategory.GENERIC)
                .audience(Audience.none())
                .build();

        broadcaster.broadcast(cmd);

        verify(notificationRepository, never()).save(any(Notification.class));
        verifyNoInteractions(natsPublisher);
    }

    @Test
    @DisplayName("Given a command with only machineAudience, when broadcast is called, then MACHINE read_state rows are created, publishToMachine fires per machine, and the channel dispatcher is never called — machines are agents, not phones")
    void machine_only_command_fans_out_to_machine_path() {
        NotificationCommand cmd = command("Ticket update", NotificationCategory.TICKETS)
                .audience(Audience.machines("m-1", "m-2"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService, times(1)).createForAudience(
                argThat(notificationWith("notif-id-1", NotificationCategory.TICKETS)), any(), eq(RecipientType.MACHINE), eq(Set.of("m-1", "m-2")), any());
        verify(readStateService, never()).createForAudience(
                any(Notification.class), any(), eq(RecipientType.USER), any(), any());
        verify(natsPublisher).publishToMachine(eq("m-1"), any(Notification.class), eq(NotificationCategory.TICKETS));
        verify(natsPublisher).publishToMachine(eq("m-2"), any(Notification.class), eq(NotificationCategory.TICKETS));
        verify(natsPublisher, never()).publishToUser(anyString(), any(Notification.class), any(NotificationCategory.class));
        verify(channelDispatcher, never()).dispatch(any(), any(Notification.class), any(NotificationCategory.class));
    }

    @Test
    @DisplayName("Given a command carrying both admin and machine audiences, when broadcast is called, then two separate createForAudience invocations (one per RecipientType) and both publish loops fire")
    void mixed_audience_fans_out_to_both_paths() {
        NotificationCommand cmd = command("Ticket status changed", NotificationCategory.TICKETS)
                .audience(Audience.users("admin-1").andMachines("m-1"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService).createForAudience(
                argThat(notificationWith("notif-id-1", NotificationCategory.TICKETS)), any(), eq(RecipientType.USER), eq(Set.of("admin-1")), any());
        verify(readStateService).createForAudience(
                argThat(notificationWith("notif-id-1", NotificationCategory.TICKETS)), any(), eq(RecipientType.MACHINE), eq(Set.of("m-1")), any());
        verify(natsPublisher).publishToUser(eq("admin-1"), any(Notification.class), eq(NotificationCategory.TICKETS));
        verify(natsPublisher).publishToMachine(eq("m-1"), any(Notification.class), eq(NotificationCategory.TICKETS));
    }

    @Test
    @DisplayName("Given the NATS publisher dependency is absent (Optional.empty), when broadcast is called, then the Notification is still persisted and read_state rows are created — clients reconcile via GraphQL catch-up")
    void no_publisher_persists_without_nats() {
        NotificationBroadcaster bcWithoutNats = newBroadcaster(Optional.empty(), true);
        NotificationCommand cmd = command("Approval", NotificationCategory.MINGO)
                .audience(Audience.users("admin-1"))
                .build();

        Notification result = bcWithoutNats.broadcast(cmd);

        assertThat(result.getId()).isEqualTo("notif-id-1");
        verify(notificationRepository).save(any(Notification.class));
        verify(readStateService).createForAudience(
                argThat(notificationWith("notif-id-1", NotificationCategory.MINGO)), any(), eq(RecipientType.USER), eq(Set.of("admin-1")), any());
        verifyNoInteractions(natsPublisher);
    }

    @Test
    @DisplayName("Given a command, when broadcast persists the Notification, then title, description, severity and category are copied from the Command verbatim onto the document passed to save()")
    void persisted_notification_carries_command_fields() {
        NotificationCommand cmd = command("Bulk approval", NotificationCategory.MINGO)
                .description("Requested by 3 admins")
                .severity(NotificationSeverity.WARNING)
                .audience(Audience.users("admin-1"))
                .build();

        broadcaster.broadcast(cmd);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(captor.capture());
        Notification persisted = captor.getValue();
        assertThat(persisted.getTitle()).isEqualTo("Bulk approval");
        assertThat(persisted.getDescription()).isEqualTo("Requested by 3 admins");
        assertThat(persisted.getSeverity()).isEqualTo(NotificationSeverity.WARNING);
        assertThat(persisted.getCategory()).isEqualTo(NotificationCategory.MINGO);
    }

    @Test
    @DisplayName("Given a command, when broadcast returns, then the returned Notification is the saved one (with id populated) — caller must rely on the persisted id, not on a builder-only object")
    void broadcast_returns_persisted_notification() {
        NotificationCommand cmd = command("X", NotificationCategory.GENERIC)
                .audience(Audience.users("admin-1"))
                .build();

        Notification result = broadcaster.broadcast(cmd);

        assertThat(result.getId()).isEqualTo("notif-id-1");
    }

    @Test
    @DisplayName("Given a command, when broadcast is called, then NotificationReadState is created with the command's category — denormalization keeps unreadCountsByCategory aggregation lookup-free")
    void category_is_denormalized_into_read_state() {
        NotificationCommand cmd = command("Ticket status", NotificationCategory.TICKETS)
                .audience(Audience.users("admin-1"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService).createForAudience(
                argThat(notificationWith(null, NotificationCategory.TICKETS)), any(), eq(RecipientType.USER), any(), any());
    }

    @Test
    @DisplayName("Given createForAudience throws a non-dup-key RuntimeException, when broadcast is called, then the just-persisted Notification doc is deleted by id and the exception is re-thrown — invisible orphans are not left behind and NATS publish is skipped")
    void create_for_audience_failure_triggers_orphan_cleanup_and_skips_nats() {
        doThrow(new RuntimeException("mongo down")).when(readStateService).createForAudience(
                any(Notification.class), any(), eq(RecipientType.USER), any(), any());
        NotificationCommand cmd = command("Approval", NotificationCategory.MINGO)
                .audience(Audience.users("admin-1"))
                .build();

        assertThatThrownBy(() -> broadcaster.broadcast(cmd))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("mongo down");

        verify(notificationRepository).deleteById("notif-id-1");
        verifyNoInteractions(natsPublisher);
    }

    @Test
    @DisplayName("Given the NATS publisher throws RuntimeException for one recipient, when broadcast is called, then subsequent recipients still receive publishToUser/publishToMachine — one bad send does not poison the loop")
    void nats_publish_failure_for_one_recipient_does_not_skip_others() {
        doThrow(new RuntimeException("nats reject")).when(natsPublisher).publishToUser(eq("admin-1"), any(Notification.class), any(NotificationCategory.class));
        NotificationCommand cmd = command("Approval", NotificationCategory.MINGO)
                .audience(Audience.users("admin-1", "admin-2", "admin-3").andMachines("m-1"))
                .build();

        broadcaster.broadcast(cmd);

        verify(natsPublisher).publishToUser(eq("admin-1"), any(Notification.class), any(NotificationCategory.class));
        verify(natsPublisher).publishToUser(eq("admin-2"), any(Notification.class), any(NotificationCategory.class));
        verify(natsPublisher).publishToUser(eq("admin-3"), any(Notification.class), any(NotificationCategory.class));
        verify(natsPublisher).publishToMachine(eq("m-1"), any(Notification.class), any(NotificationCategory.class));
    }

    @Test
    @DisplayName("Given the notifications feature flag is disabled, when broadcast is called, then nothing is persisted, published or dispatched and null is returned — the feature stays fully dormant")
    void disabled_feature_flag_makes_broadcast_a_noop() {
        NotificationBroadcaster disabled = newBroadcaster(Optional.of(natsPublisher), false);
        NotificationCommand cmd = command("Approval required", NotificationCategory.MINGO)
                .audience(Audience.users("admin-1"))
                .build();

        Notification result = disabled.broadcast(cmd);

        assertThat(result).isNull();
        verifyNoInteractions(notificationRepository, readStateService, natsPublisher, channelDispatcher);
    }

    @Test
    @DisplayName("Given a command with admin and machine audiences, when broadcast is called, then the channel dispatcher is handed exactly the admin set once — never a machine")
    void dispatch_receives_admin_audience_only() {
        NotificationCommand cmd = command("Approval required", NotificationCategory.MINGO)
                .audience(Audience.users("admin-1", "admin-2").andMachines("m-1"))
                .build();

        broadcaster.broadcast(cmd);

        verify(channelDispatcher, times(1)).dispatch(
                eq(Set.of("admin-1", "admin-2")), any(Notification.class), eq(NotificationCategory.MINGO));
    }

    @Test
    @DisplayName("Given the NATS publisher is absent, when broadcast is called, then the channel dispatcher STILL fires — the two sinks are independent (sockets reach a foreground client, a channel reaches a backgrounded one), not a fallback chain")
    void dispatch_fires_even_without_nats_publisher() {
        NotificationBroadcaster noNats = newBroadcaster(Optional.empty(), true);
        NotificationCommand cmd = command("Approval required", NotificationCategory.MINGO)
                .audience(Audience.users("admin-1"))
                .build();

        noNats.broadcast(cmd);

        verify(channelDispatcher).dispatch(eq(Set.of("admin-1")), any(Notification.class), any(NotificationCategory.class));
    }

    @Test
    @DisplayName("Given an updated notification, when update is called, then it persists and re-publishes UPDATED to each recipient on their own subject — user on the user subject, machine on the machine subject")
    void update_republishes_to_each_recipient_on_the_right_subject() {
        Notification updated = updatedNotification();
        when(readStateService.findRecipients("notif-id-1")).thenReturn(List.of(
                recipient("admin-1", RecipientType.USER, ReadStatus.UNREAD),
                recipient("m-1", RecipientType.MACHINE, ReadStatus.UNREAD)));

        broadcaster.update(updated);

        verify(notificationRepository).save(updated);
        verify(natsPublisher).publishUpdateToUser(eq("admin-1"), any(Notification.class), eq(NotificationCategory.TICKETS));
        verify(natsPublisher).publishUpdateToMachine(eq("m-1"), any(Notification.class), eq(NotificationCategory.TICKETS));
    }

    @Test
    @DisplayName("Given a recipient who DELETED the card, when update re-publishes, then that recipient is skipped while the others still get it — re-publishing UPDATED would resurrect a card the user removed")
    void update_does_not_resurrect_a_deleted_card() {
        Notification updated = updatedNotification();
        when(readStateService.findRecipients("notif-id-1")).thenReturn(List.of(
                recipient("deleter", RecipientType.USER, ReadStatus.DELETED),
                recipient("reader", RecipientType.USER, ReadStatus.READ)));

        broadcaster.update(updated);

        verify(natsPublisher, never()).publishUpdateToUser(eq("deleter"), any(Notification.class), any(NotificationCategory.class));
        verify(natsPublisher).publishUpdateToUser(eq("reader"), any(Notification.class), any(NotificationCategory.class));
    }

    @Test
    @DisplayName("Given the publish throws for one recipient, when update re-publishes, then the remaining recipients still receive it — one bad send does not poison the loop")
    void update_publish_failure_for_one_recipient_does_not_skip_others() {
        Notification updated = updatedNotification();
        doThrow(new RuntimeException("nats reject")).when(natsPublisher)
                .publishUpdateToUser(eq("a"), any(Notification.class), any(NotificationCategory.class));
        when(readStateService.findRecipients("notif-id-1")).thenReturn(List.of(
                recipient("a", RecipientType.USER, ReadStatus.UNREAD),
                recipient("b", RecipientType.USER, ReadStatus.UNREAD)));

        broadcaster.update(updated);

        verify(natsPublisher).publishUpdateToUser(eq("b"), any(Notification.class), any(NotificationCategory.class));
    }

    @Test
    @DisplayName("Given the notifications feature flag is disabled, when update is called, then nothing is persisted or published — update stays dormant like broadcast")
    void update_is_a_noop_when_the_feature_is_disabled() {
        NotificationBroadcaster disabled = newBroadcaster(Optional.of(natsPublisher), false);

        disabled.update(updatedNotification());

        verifyNoInteractions(notificationRepository, readStateService, natsPublisher);
    }

    @Test
    @DisplayName("Given an admin whose settings mute the notification's group, when broadcast runs, then that admin gets NO read-state row, NO socket message and NO push — the others are untouched")
    void opted_out_admin_never_existed_for_this_notification() {
        when(settingsRepository.findByUserIdIn(anyCollection())).thenReturn(List.of(
                settings("muter", true, Set.of(NotificationSettingGroup.TICKET_ASSIGNED))));
        NotificationCommand cmd = command("Assigned", NotificationCategory.TICKETS)
                .settingsGroup(NotificationSettingGroup.TICKET_ASSIGNED)
                .audience(Audience.users("muter", "keeper"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService).createForAudience(
                any(Notification.class), any(), eq(RecipientType.USER), eq(Set.of("keeper")), any());
        verify(natsPublisher, never()).publishToUser(eq("muter"), any(Notification.class), any(NotificationCategory.class));
        verify(channelDispatcher).dispatch(eq(Set.of("keeper")), any(Notification.class), any(NotificationCategory.class));
    }

    @Test
    @DisplayName("Given an admin whose MASTER switch is off, when broadcast runs, then they are dropped whatever the group — even for a type with no checkbox at all")
    void master_off_mutes_everything_including_ungrouped_types() {
        when(settingsRepository.findByUserIdIn(anyCollection())).thenReturn(List.of(
                settings("off", false, null)));
        NotificationCommand cmd = command("X", NotificationCategory.GENERIC)
                .audience(Audience.users("off", "on"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService).createForAudience(
                any(Notification.class), any(), eq(RecipientType.USER), eq(Set.of("on")), any());
    }

    @Test
    @DisplayName("Given a muted GROUP but a type with no checkbox, when broadcast runs, then the admin still receives it — an unmapped type cannot be muted, deliberately fail-open")
    void ungrouped_type_ignores_group_mutes() {
        when(settingsRepository.findByUserIdIn(anyCollection())).thenReturn(List.of(
                settings("a1", true, Set.of(NotificationSettingGroup.TICKET_ASSIGNED))));
        NotificationCommand cmd = command("X", NotificationCategory.GENERIC)
                .audience(Audience.users("a1"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService).createForAudience(
                any(Notification.class), any(), eq(RecipientType.USER), eq(Set.of("a1")), any());
    }

    @Test
    @DisplayName("Given the settings lookup throws, when broadcast runs, then no admin is delivered — like any other Mongo failure in broadcast, we never deliver against unknown preferences")
    void settings_lookup_failure_drops_all_admins() {
        when(settingsRepository.findByUserIdIn(anyCollection())).thenThrow(new RuntimeException("mongo down"));
        NotificationCommand cmd = command("X", NotificationCategory.GENERIC)
                .audience(Audience.users("a1", "a2"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService, never()).createForAudience(
                any(Notification.class), any(), eq(RecipientType.USER), any(), any());
        verify(notificationRepository, never()).save(any(Notification.class));
    }

    @Test
    @DisplayName("Given every admin opted out and no machine audience, when broadcast runs, then nothing is persisted at all — no invisible orphan docs")
    void fully_muted_dispatch_persists_nothing() {
        when(settingsRepository.findByUserIdIn(anyCollection())).thenReturn(List.of(
                settings("a1", false, null)));
        NotificationCommand cmd = command("X", NotificationCategory.GENERIC)
                .audience(Audience.users("a1"))
                .build();

        Notification result = broadcaster.broadcast(cmd);

        assertThat(result).isNull();
        verify(notificationRepository, never()).save(any(Notification.class));
        verify(readStateService, never()).createForAudience(
                any(Notification.class), any(), any(RecipientType.class), any(), any());
    }

    @Test
    @DisplayName("Given every admin opted out, when broadcast runs, then no USER rows, no user publishes and no dispatch — but machines still receive theirs")
    void all_admins_opted_out_still_serves_machines() {
        when(settingsRepository.findByUserIdIn(anyCollection())).thenReturn(List.of(
                settings("a1", false, null)));
        NotificationCommand cmd = command("X", NotificationCategory.GENERIC)
                .audience(Audience.users("a1").andMachines("m-1"))
                .build();

        broadcaster.broadcast(cmd);

        verify(readStateService, never()).createForAudience(
                any(Notification.class), any(), eq(RecipientType.USER), any(), any());
        verify(readStateService).createForAudience(
                any(Notification.class), any(), eq(RecipientType.MACHINE), eq(Set.of("m-1")), any());
        verify(channelDispatcher, never()).dispatch(any(), any(Notification.class), any(NotificationCategory.class));
    }

    private NotificationBroadcaster newBroadcaster(Optional<NotificationNatsPublisher> publisher, boolean notificationsEnabled) {
        NotificationBroadcaster bc = new NotificationBroadcaster(
                notificationRepository, readStateService, publisher, channelDispatcher,
                audienceResolver, settingsRepository,
                Mappers.getMapper(NotificationDocumentMapper.class), mock(ApplicationEventPublisher.class));
        ReflectionTestUtils.setField(bc, "notificationsEnabled", notificationsEnabled);
        return bc;
    }

    private static NotificationCommand.NotificationCommandBuilder command(String title, NotificationCategory category) {
        return NotificationCommand.builder()
                .title(title)
                .severity(NotificationSeverity.INFO)
                .type(TestType.TICKET_ASSIGNED)
                .category(category)
                .attributes(Map.of());
    }

    private static Notification updatedNotification() {
        return Notification.builder().id("notif-id-1").category(NotificationCategory.TICKETS).build();
    }

    private static NotificationSettings settings(String userId, boolean enabled,
                                                 Set<NotificationSettingGroup> mutedGroups) {
        return NotificationSettings.builder().userId(userId).enabled(enabled).mutedGroups(mutedGroups).build();
    }

    private static NotificationReadState recipient(String recipientId, RecipientType type, ReadStatus status) {
        NotificationReadState readState = new NotificationReadState();
        readState.setRecipientId(recipientId);
        readState.setRecipientType(type);
        readState.setStatus(status);
        return readState;
    }

    private static ArgumentMatcher<Notification> notificationWith(String id, NotificationCategory category) {
        return notification -> (id == null || id.equals(notification.getId())) && notification.getCategory() == category;
    }
}
