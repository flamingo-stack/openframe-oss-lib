package com.openframe.api.service;

import com.openframe.api.dto.NotificationSettingsView;
import com.openframe.api.dto.NotificationTypeSetting;
import com.openframe.api.dto.NotificationTypeSettingInput;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolCredentials;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.AUTH_PASSWORD_LOGIN_TOGGLE;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_DELETE;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_TOGGLE;
import static com.openframe.data.document.audit.AuditActorType.USER;
import static com.openframe.data.document.notification.NotificationSettingGroup.MINGO_MESSAGES;
import static com.openframe.data.document.notification.NotificationSettingGroup.TICKET_ASSIGNED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApiServiceAuditTest {

    private static final IllegalStateException NOT_A_USER =
            new IllegalStateException("Notification settings belong to users only");
    private static final AuditActor CALLER =
            new AuditActor(USER, "u-1", "Jane Doe", "jane@acme.io", List.of("ADMIN"), "tenant-1", null, null);
    private static final List<NotificationTypeSettingInput> MINGO_MESSAGES_MUTED = List.of(
            new NotificationTypeSettingInput(TICKET_ASSIGNED, true),
            new NotificationTypeSettingInput(MINGO_MESSAGES, false));

    @Mock
    private AuditedMethodRunner auditedMethodRunner;
    @Mock
    private AuditRecorder auditRecorder;
    @Captor
    private ArgumentCaptor<AuditEntry> entryCaptor;
    @Captor
    private ArgumentCaptor<AuditCall> callCaptor;
    @Captor
    private ArgumentCaptor<AuditedWork<Object, RuntimeException>> contextWorkCaptor;
    @Captor
    private ArgumentCaptor<AuditedWork<Object, RuntimeException>> ownAccountDeleteWorkCaptor;
    @Captor
    private ArgumentCaptor<AuditActor> actorCaptor;
    @InjectMocks
    private ApiServiceAudit apiServiceAudit;

    private Object savedSettings;

    @Test
    void viewAuditLog_oneCustomersLog_storesTheViewUnderThatCustomer() {
        // execution
        apiServiceAudit.viewAuditLog(AuditEventFilterCriteria.builder().organizationIds(List.of("org-1")).build(),
                () -> null);

        // verifications
        assertThat(runCall().organizationIdOf().apply(null)).isEqualTo("org-1");
    }

    @ParameterizedTest
    @MethodSource("logsOfMoreThanOneCustomer")
    void viewAuditLog_logOfMoreThanOneCustomer_storesTheViewUnderNone(AuditEventFilterCriteria criteria) {
        // execution
        apiServiceAudit.viewAuditLog(criteria, () -> null);

        // verifications
        assertThat(runCall().organizationIdOf().apply(null)).isNull();
    }

    static Stream<AuditEventFilterCriteria> logsOfMoreThanOneCustomer() {
        return Stream.of(
                AuditEventFilterCriteria.builder().organizationIds(List.of("org-1", "org-2")).build(),
                AuditEventFilterCriteria.builder().organizationIds(List.of("org-1")).withoutOrganization(true).build());
    }

    @Test
    void viewAuditLog_switchesThatAreOff_storesNeither() {
        // execution
        apiServiceAudit.viewAuditLog(AuditEventFilterCriteria.builder().search(" ").build(), () -> null);

        // verifications
        assertThat(runCall().detailsOf().apply(null))
                .containsEntry("withoutOrganization", null)
                .containsEntry("topLevelOnly", null)
                .containsEntry("search", null);
    }

    @Test
    void viewAuditLog_switchesThatAreOn_storesThem() {
        // setup
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder()
                .withoutOrganization(true).topLevelOnly(true).search("x").build();

        // execution
        apiServiceAudit.viewAuditLog(criteria, () -> null);

        // verifications
        assertThat(runCall().detailsOf().apply(null))
                .containsEntry("withoutOrganization", true)
                .containsEntry("topLevelOnly", true)
                .containsEntry("search", "x");
    }

    @Test
    void viewLogDetails_eventGone_filesTheRefusalUnderNoCustomerOrDevice() {
        // execution
        apiServiceAudit.viewLogDetails("evt-1", "FLEET", "LOGIN", "2026-10-01", () -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.organizationIdOf().apply(null)).isNull();
        assertThat(call.deviceIdOf().apply(null)).isNull();
    }

    @Test
    void toggleSsoConfig_passwordSignInByItsShortName_recordedAsAPasswordSignInToggle() {
        // execution
        apiServiceAudit.toggleSsoConfig("openframe", true, false, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(AUTH_PASSWORD_LOGIN_TOGGLE), eq(AuditTargetType.SSO_CONFIG),
                eq("openframe-sso"), eq(Map.of("enabled", false)), any());
    }

    @Test
    void toggleSsoConfig_ssoProvider_recordedAsAnSsoToggleOfThatProvider() {
        // execution
        apiServiceAudit.toggleSsoConfig("google", false, true, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(SSO_CONFIG_TOGGLE), eq(AuditTargetType.SSO_CONFIG), eq("google"),
                eq(Map.of("enabled", true)), any());
    }

    @Test
    void deleteSsoConfig_passwordSignInByItsShortName_recordedAsTurningPasswordSignInBackOn() {
        // execution
        apiServiceAudit.deleteSsoConfig("openframe", true, () -> true);

        // verifications
        AuditCall call = runCall();
        assertThat(call.action()).isEqualTo(AUTH_PASSWORD_LOGIN_TOGGLE);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("openframe-sso");
        assertThat(call.detailsOf().apply(true)).isEqualTo(Map.of("enabled", true));
    }

    @Test
    void deleteSsoConfig_ssoProvider_recordedAsAnSsoDeleteOfThatProvider() {
        // execution
        apiServiceAudit.deleteSsoConfig("microsoft", false, () -> true);

        // verifications
        AuditCall call = runCall();
        assertThat(call.action()).isEqualTo(SSO_CONFIG_DELETE);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("microsoft");
    }

    @Test
    void deleteSsoConfig_nothingDeleted_storesNoEvent() {
        // execution
        apiServiceAudit.deleteSsoConfig("microsoft", false, () -> false);

        // verifications
        assertThat(runCall().storeIf().test(false)).isFalse();
    }

    @Test
    void updateNotificationSettings_savedWithoutChange_recordsNoChanges() {
        // execution
        Map<String, AuditChange> changes = changesOfSave(notificationSettings(true, false),
                notificationSettings(true, false));

        // verifications
        assertThat(changes).isEmpty();
    }

    @Test
    void updateNotificationSettings_masterSwitchTurnedOff_recordsOnlyTheSwitch() {
        // execution
        Map<String, AuditChange> changes = changesOfSave(notificationSettings(true, false),
                notificationSettings(false, false));

        // verifications
        assertThat(changes).containsExactlyEntriesOf(Map.of("enabled", new AuditChange(true, false)));
    }

    @Test
    void updateNotificationSettings_groupUnticked_recordsOnlyTheMutedGroupsByName() {
        // execution
        Map<String, AuditChange> changes = changesOfSave(notificationSettings(true, true),
                notificationSettings(true, false));

        // verifications
        assertThat(changes).containsExactlyEntriesOf(
                Map.of("mutedGroups", new AuditChange(List.of(), List.of("MINGO_MESSAGES"))));
    }

    @Test
    void updateNotificationSettings_refused_keepsTheAskedSwitchAndMutedGroups() {
        // setup
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenThrow(NOT_A_USER);

        // execution
        assertThatThrownBy(() -> apiServiceAudit.updateNotificationSettings("machine-7", false, MINGO_MESSAGES_MUTED,
                () -> null, () -> null)).isSameAs(NOT_A_USER);

        // verifications
        assertThat(runCall().detailsOf().apply(null)).containsExactlyInAnyOrderEntriesOf(
                Map.of("enabled", false, "mutedGroups", List.of(MINGO_MESSAGES)));
    }

    @Test
    void updateNotificationSettings_refusedWithoutTypeSettings_keepsTheAskedSwitch() {
        // setup
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenThrow(NOT_A_USER);

        // execution
        assertThatThrownBy(() -> apiServiceAudit.updateNotificationSettings("machine-7", false, null,
                () -> null, () -> null)).isSameAs(NOT_A_USER);

        // verifications
        assertThat(runCall().detailsOf().apply(null))
                .hasSize(2)
                .containsEntry("enabled", false)
                .containsEntry("mutedGroups", null);
    }

    @Test
    void viewToolCredentials_storedPasswordAsked_storesTheView() {
        // setup
        IntegratedTool tool = fleetWithCredentials();

        // execution
        apiServiceAudit.viewToolCredentials(tool, "password"::equals);

        // verifications
        assertThat(runCall().storeIf().test(tool.getCredentials())).isTrue();
    }

    @Test
    void viewToolCredentials_noSecretPartAsked_storesNoView() {
        // setup
        IntegratedTool tool = fleetWithCredentials();

        // execution
        apiServiceAudit.viewToolCredentials(tool, _ -> false);

        // verifications
        assertThat(runCall().storeIf().test(tool.getCredentials())).isFalse();
    }

    @Test
    void inviteUser_emailWithCapitals_namesTheEventByTheLowercaseEmail() {
        // execution
        apiServiceAudit.inviteUser("Bob@Acme.com", () -> null);

        // verifications
        assertThat(runCall().targetNameOf().apply(null)).isEqualTo("bob@acme.com");
    }

    @Test
    void recordInvitationRefused_emailWithCapitals_namesTheEventByTheLowercaseEmail() {
        // execution
        apiServiceAudit.recordInvitationRefused("Live@acme.io", "Already invited");

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue().getTargetName()).isEqualTo("live@acme.io");
    }

    @Test
    void deleteOwnAccount_activeAccount_storesOnlyTheSelfDeletedStatus() {
        // setup
        AuditCall call = ownAccountDeleteCall(() -> true);

        // execution
        Object deleted = ownAccountDeleteWorkCaptor.getValue().run();

        // verifications
        assertThat(call.storeIf().test(deleted)).isTrue();
        assertThat(call.detailsOf().apply(deleted)).containsExactlyEntriesOf(Map.of("status", "SELF_DELETED"));
    }

    @Test
    void deleteOwnAccount_accountNoLongerActive_storesNoEvent() {
        // setup
        AuditCall call = ownAccountDeleteCall(() -> false);

        // execution
        Object deleted = ownAccountDeleteWorkCaptor.getValue().run();

        // verifications
        assertThat(call.storeIf().test(deleted)).isFalse();
    }

    @Test
    void deleteOwnAccount_signedInUser_eventKeepsTheirIdWithoutNameOrEmail() {
        // setup
        when(auditRecorder.context()).thenReturn(new AuditContext(CALLER, null, null));

        // execution
        apiServiceAudit.deleteOwnAccount("u-1", () -> true);

        // verifications
        verify(auditRecorder).context(actorCaptor.capture());
        assertThat(actorCaptor.getValue())
                .returns("u-1", AuditActor::id)
                .returns(null, AuditActor::name)
                .returns(null, AuditActor::email);
    }

    @Test
    void deleteOwnAccount_refused_storesNoDeletedStatus() {
        // execution
        AuditCall call = ownAccountDeleteCall(() -> true);

        // verifications
        assertThat(call.detailsOf().apply(null)).isEmpty();
    }

    private Map<String, AuditChange> changesOfSave(NotificationSettingsView before, NotificationSettingsView after) {
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenAnswer(call -> {
            savedSettings = call.<AuditedWork<?, ?>>getArgument(1).run();
            return savedSettings;
        });
        apiServiceAudit.updateNotificationSettings("user-1", after.isEnabled(), MINGO_MESSAGES_MUTED,
                () -> before, () -> after);
        return runCall().changesOf().apply(savedSettings);
    }

    private static NotificationSettingsView notificationSettings(boolean enabled, boolean mingoMessagesOn) {
        return new NotificationSettingsView(enabled, List.of(
                new NotificationTypeSetting(TICKET_ASSIGNED, "Ticket assigned", true),
                new NotificationTypeSetting(MINGO_MESSAGES, "New messages from Mingo", mingoMessagesOn)));
    }

    private static IntegratedTool fleetWithCredentials() {
        ToolCredentials credentials = new ToolCredentials();
        credentials.setUsername("admin");
        credentials.setPassword("s3cret");
        return IntegratedTool.builder().id("fleetmdm-server").credentials(credentials).build();
    }

    private AuditCall ownAccountDeleteCall(BooleanSupplier delete) {
        when(auditRecorder.context()).thenReturn(new AuditContext(CALLER, null, null));
        apiServiceAudit.deleteOwnAccount("u-1", delete);
        verify(auditRecorder).runInContext(any(), contextWorkCaptor.capture());
        contextWorkCaptor.getValue().run();
        verify(auditedMethodRunner).run(callCaptor.capture(), ownAccountDeleteWorkCaptor.capture());
        return callCaptor.getValue();
    }

    private AuditCall runCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }
}
