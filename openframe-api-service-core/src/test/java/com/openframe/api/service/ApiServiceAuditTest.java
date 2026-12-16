package com.openframe.api.service;

import com.openframe.api.dto.NotificationSettingsView;
import com.openframe.api.dto.NotificationTypeSetting;
import com.openframe.api.dto.NotificationTypeSettingInput;
import com.openframe.api.dto.SSOConfigRequest;
import com.openframe.api.dto.SSOConfigResponse;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.LogDetails;
import com.openframe.api.dto.timetracking.CreateTimeEntryCommand;
import com.openframe.api.dto.timetracking.UpdateTimeEntryCommand;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.timetracking.TimeEntry;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.SSO_DOMAIN_VERIFY;
import static com.openframe.data.document.audit.AuditAction.AUDIT_LOG_VIEW;
import static com.openframe.data.document.audit.AuditAction.AUTH_PASSWORD_LOGIN_TOGGLE;
import static com.openframe.data.document.audit.AuditAction.INVITATION_CREATE;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_DELETE;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_TOGGLE;
import static com.openframe.data.document.audit.AuditAction.USER_OWNERSHIP_TRANSFER;
import static com.openframe.data.document.audit.AuditActorType.USER;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.notification.NotificationSettingGroup.MINGO_MESSAGES;
import static com.openframe.data.document.notification.NotificationSettingGroup.TICKET_ASSIGNED;
import static com.openframe.data.document.sso.SSOConfig.OPENFRAME_PROVIDER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApiServiceAuditTest {

    private static final Instant STARTED_AT = Instant.parse("2026-11-20T09:00:00Z");
    private static final Map<String, Object> OWNER_TICKET_DURATION_AND_START = Map.of("userId", "employee-1",
            "ticketIds", List.of("ticket-1"), "durationSeconds", 7200L, "startedAt", STARTED_AT);
    private static final TimeEntry SAVED_ENTRY = TimeEntry.builder().id("entry-1").build();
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
    @InjectMocks
    private ApiServiceAudit apiServiceAudit;

    private Object savedSettings;

    @Test
    void viewAuditLog_listOfTheWholeLog_storesTheView() {
        // execution
        apiServiceAudit.viewAuditLog(AuditEventFilterCriteria.builder().build(), () -> null);

        // verifications
        assertThat(runCall().action()).isEqualTo(AUDIT_LOG_VIEW);
    }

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
        assertThat(runCall().detailsFromResult().apply(null))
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
        assertThat(runCall().detailsFromResult().apply(null))
                .containsEntry("withoutOrganization", true)
                .containsEntry("topLevelOnly", true)
                .containsEntry("search", "x");
    }

    @Test
    void viewLogDetails_eventFound_filesTheViewUnderItsCustomerAndDevice() {
        // setup
        LogDetails found = LogDetails.builder().organizationId("org-1").deviceId("device-7").build();

        // execution
        apiServiceAudit.viewLogDetails("evt-1", "FLEET", "LOGIN", "2026-10-01", () -> found);

        // verifications
        AuditCall call = runCall();
        assertThat(call.organizationIdOf().apply(found)).isEqualTo("org-1");
        assertThat(call.deviceIdOf().apply(found)).isEqualTo("device-7");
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
    void setSsoConfig_newProvider_storesTheSettingsItWasSavedWith() {
        // setup
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        SSOConfigRequest requested = ssoRequest(null, " Example.com ");
        SSOConfigResponse saved = savedSsoConfig();

        // execution
        apiServiceAudit.setSsoConfig("microsoft", requested, () -> true, () -> saved);

        // verifications
        assertThat(runCall().detailsFromResult().apply(saved)).containsOnly(
                entry("clientId", "client-1"), entry("msTenantId", "tenant-1"), entry("autoProvisionUsers", false),
                entry("allowedDomains", List.of("example.com")), entry("enabled", true));
    }

    @Test
    void setSsoConfig_existingProvider_storesNoSettings() {
        // setup
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        SSOConfigRequest requested = ssoRequest(null, " Example.com ");
        SSOConfigResponse saved = savedSsoConfig();

        // execution
        apiServiceAudit.setSsoConfig("microsoft", requested, () -> false, () -> saved);

        // verifications
        assertThat(runCall().detailsFromResult().apply(saved)).isEmpty();
    }

    @Test
    void setSsoConfig_refused_keepsTheAskedSettingsWithoutEnabled() {
        // setup
        SSOConfigRequest requested = ssoRequest(true, "gmail.com");

        // execution
        apiServiceAudit.setSsoConfig("microsoft", requested, () -> true, () -> null);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null)).containsOnly(
                entry("clientId", "client-1"), entry("msTenantId", "tenant-1"), entry("autoProvisionUsers", true),
                entry("allowedDomains", List.of("gmail.com")), entry("enabled", null));
    }

    @Test
    void setSsoConfig_refused_namedByTheProvider() {
        // setup
        SSOConfigRequest requested = ssoRequest(true, "gmail.com");

        // execution
        apiServiceAudit.setSsoConfig("microsoft", requested, () -> true, () -> null);

        // verifications
        assertThat(runCall().targetNameOf().apply(null)).isEqualTo("microsoft");
    }

    @Test
    void verifySsoDomain_recordedAsADomainVerificationOfThatProvider() {
        // execution
        apiServiceAudit.verifySsoDomain("google", "acme.com", () -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.action()).isEqualTo(SSO_DOMAIN_VERIFY);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("google");
        assertThat(call.targetNameOf().apply(null)).isEqualTo("google");
    }

    @Test
    void toggleSsoConfig_passwordSignInByItsShortName_recordedAsAPasswordSignInToggle() {
        // execution
        apiServiceAudit.toggleSsoConfig("openframe", true, false, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(AUTH_PASSWORD_LOGIN_TOGGLE), eq(AuditTargetType.SSO_CONFIG),
                eq(OPENFRAME_PROVIDER), eq(Map.of("enabled", false)), any());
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
    void deleteSsoConfig_passwordSignIn_recordedAsTurningPasswordSignInBackOn() {
        // execution
        apiServiceAudit.deleteSsoConfig(OPENFRAME_PROVIDER, true, () -> true);

        // verifications
        AuditCall call = runCall();
        assertThat(call.action()).isEqualTo(AUTH_PASSWORD_LOGIN_TOGGLE);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo(OPENFRAME_PROVIDER);
        assertThat(call.detailsFromResult().apply(true)).isEqualTo(Map.of("enabled", true));
    }

    @Test
    void deleteSsoConfig_ssoProvider_recordedAsAnSsoDeleteNamedAfterThatProvider() {
        // execution
        apiServiceAudit.deleteSsoConfig("microsoft", false, () -> true);

        // verifications
        AuditCall call = runCall();
        assertThat(call.action()).isEqualTo(SSO_CONFIG_DELETE);
        assertThat(call.targetType()).isEqualTo(AuditTargetType.SSO_CONFIG);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("microsoft");
        assertThat(call.targetNameOf().apply(true)).isEqualTo("microsoft");
        assertThat(call.compare()).isFalse();
        assertThat(call.storeIf().test(false)).isFalse();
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
        assertThat(runCall().detailsFromResult().apply(null)).containsExactlyInAnyOrderEntriesOf(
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
        assertThat(runCall().detailsFromResult().apply(null))
                .hasSize(2)
                .containsEntry("enabled", false)
                .containsEntry("mutedGroups", null);
    }

    @Test
    void createTimeEntry_refused_keepsTheAskedOwnerTicketDurationAndStart() {
        // execution
        apiServiceAudit.createTimeEntry(createTimeEntryCommand(), () -> null);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null))
                .containsExactlyInAnyOrderEntriesOf(OWNER_TICKET_DURATION_AND_START);
    }

    @Test
    void createTimeEntry_refused_filesTheEventUnderTheAskedCustomer() {
        // execution
        apiServiceAudit.createTimeEntry(createTimeEntryCommand(), () -> null);

        // verifications
        assertThat(runCall().organizationIdOf().apply(null)).isEqualTo("org-1");
    }

    @Test
    void createTimeEntry_created_doesNotFileTheEventUnderTheAskedCustomer() {
        // execution
        apiServiceAudit.createTimeEntry(createTimeEntryCommand(), () -> SAVED_ENTRY);

        // verifications
        assertThat(runCall().organizationIdOf().apply(SAVED_ENTRY)).isNull();
    }

    @Test
    void updateTimeEntry_refused_keepsTheAskedOwnerTicketDurationAndStart() {
        // execution
        apiServiceAudit.updateTimeEntry(updateTimeEntryCommand("ticket-1"), () -> null);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null))
                .containsExactlyInAnyOrderEntriesOf(OWNER_TICKET_DURATION_AND_START);
    }

    @Test
    void updateTimeEntry_refusedTicketRemoval_keepsNoTicketIds() {
        // execution
        apiServiceAudit.updateTimeEntry(updateTimeEntryCommand(""), () -> null);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null)).extractingByKey("ticketIds").isNull();
    }

    @Test
    void updateTimeEntry_saved_storesNoDetails() {
        // execution
        apiServiceAudit.updateTimeEntry(updateTimeEntryCommand("ticket-1"), () -> SAVED_ENTRY);

        // verifications
        assertThat(runCall().detailsFromResult().apply(SAVED_ENTRY)).isNull();
    }

    @Test
    void deleteTimeEntry_entryOfAnotherTechnician_keepsItsOwnerTicketDurationAndStart() {
        // setup
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        TimeEntry entry = TimeEntry.builder().id("entry-1").userId("employee-1").ticketId("ticket-1")
                .durationSeconds(7200).startedAt(STARTED_AT).build();

        // execution
        AuditCall call = deleteTimeEntryCall(() -> Optional.of(entry));

        // verifications
        assertThat(call.detailsFromResult().apply(true))
                .containsExactlyInAnyOrderEntriesOf(OWNER_TICKET_DURATION_AND_START);
    }

    @Test
    void deleteTimeEntry_entryAlreadyGone_runsWithoutDetails() {
        // setup
        when(auditedMethodRunner.isEnabled()).thenReturn(true);

        // execution
        AuditCall call = deleteTimeEntryCall(Optional::empty);

        // verifications
        assertThat(call.detailsFromResult().apply(false)).isNull();
    }

    @Test
    void deleteTimeEntry_nothingDeleted_storesNoEvent() {
        // execution
        AuditCall call = deleteTimeEntryCall(Optional::empty);

        // verifications
        assertThat(call.storeIf().test(false)).isFalse();
    }

    @Test
    void viewToolCredentials_storedPasswordAsked_storesTheViewOfThePassword() {
        // setup
        IntegratedTool tool = fleetWithCredentials();

        // execution
        apiServiceAudit.viewToolCredentials(tool, "password"::equals);

        // verifications
        AuditCall call = runCall();
        assertThat(call.storeIf().test(tool.getCredentials())).isTrue();
        assertThat(call.detailsFromResult().apply(tool.getCredentials()))
                .containsOnly(entry("fields", List.of("password")));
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
    void requestUninstall_uninstallRequested_recordedEvenWhenMachineRecordUnchanged() {
        // execution
        apiServiceAudit.requestUninstall("mach-42", () -> {
        });

        // verifications
        verify(auditedMethodRunner).runWithoutResult(callCaptor.capture(), any());
        assertThat(callCaptor.getValue().storeIfUnchanged().test(null)).isTrue();
    }

    @Test
    void inviteUser_emailWithCapitals_namesTheEventByTheLowercaseEmail() {
        // execution
        apiServiceAudit.inviteUser("Bob@Acme.com", () -> null);

        // verifications
        assertThat(runCall().targetNameOf().apply(null)).isEqualTo("bob@acme.com");
    }

    @Test
    void recordInvitationRefused_emailAlreadyInvited_recordsTheRefusalWithTheLowercaseEmailAndItsReason() {
        // execution
        apiServiceAudit.recordInvitationRefused("Live@acme.io", "Already invited");

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetName)
                .containsExactly(INVITATION_CREATE, AuditOutcome.REFUSED, "Already invited", "live@acme.io");
    }

    @Test
    void recordInvitationRefused_oneRefusal_recordsOneEntry() {
        // execution
        apiServiceAudit.recordInvitationRefused("live@acme.io", "Already invited and expired: resend that invitation");

        // verifications
        verify(auditRecorder).record(any(AuditEntry.class));
    }

    @Test
    void deleteOwnAccount_activeAccount_storesOnlyTheSelfDeletedStatus() {
        // setup
        AuditCall call = ownAccountDeleteCall(() -> true);

        // execution
        Object deleted = ownAccountDeleteWorkCaptor.getValue().run();

        // verifications
        assertThat(call.storeIf().test(deleted)).isTrue();
        assertThat(call.detailsFromResult().apply(deleted)).containsExactlyEntriesOf(Map.of("status", "SELF_DELETED"));
        assertThat(call.compare()).isFalse();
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
    void deleteOwnAccount_refused_storesNoDeletedStatus() {
        // execution
        AuditCall call = ownAccountDeleteCall(() -> true);

        // verifications
        assertThat(call.detailsFromResult().apply(null)).isEmpty();
    }

    @Test
    void recordOwnerDemoted_toAnotherActiveUser_recordsTheOldOwnersRoleChange() {
        // execution
        apiServiceAudit.recordOwnerDemoted("u-1", List.of("OWNER"), List.of("ADMIN"));

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .returns(USER_OWNERSHIP_TRANSFER, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome)
                .returns("u-1", AuditEntry::getTargetId)
                .returns(Map.of("roles", new AuditChange(List.of("OWNER"), List.of("ADMIN"))), AuditEntry::getChanges);
    }

    private static SSOConfigRequest ssoRequest(Boolean autoProvisionUsers, String domain) {
        return SSOConfigRequest.builder()
                .clientId("client-1")
                .msTenantId("tenant-1")
                .autoProvisionUsers(autoProvisionUsers)
                .allowedDomains(List.of(domain))
                .build();
    }

    private static SSOConfigResponse savedSsoConfig() {
        return SSOConfigResponse.builder()
                .clientId("client-1")
                .msTenantId("tenant-1")
                .autoProvisionUsers(false)
                .allowedDomains(List.of("example.com"))
                .enabled(true)
                .build();
    }

    private Map<String, AuditChange> changesOfSave(NotificationSettingsView before, NotificationSettingsView after) {
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenAnswer(call -> {
            savedSettings = call.<AuditedWork<?, ?>>getArgument(1).run();
            return savedSettings;
        });
        apiServiceAudit.updateNotificationSettings("user-1", after.isEnabled(), MINGO_MESSAGES_MUTED,
                () -> before, () -> after);
        return runCall().changesFromResult().apply(savedSettings);
    }

    private static NotificationSettingsView notificationSettings(boolean enabled, boolean mingoMessagesOn) {
        return new NotificationSettingsView(enabled, List.of(
                new NotificationTypeSetting(TICKET_ASSIGNED, "Ticket assigned", true),
                new NotificationTypeSetting(MINGO_MESSAGES, "New messages from Mingo", mingoMessagesOn)));
    }

    private static CreateTimeEntryCommand createTimeEntryCommand() {
        return CreateTimeEntryCommand.builder().userId("employee-1").ticketId("ticket-1").organizationId("org-1")
                .startedAt(STARTED_AT).durationSeconds(7200).build();
    }

    private static UpdateTimeEntryCommand updateTimeEntryCommand(String ticketId) {
        return UpdateTimeEntryCommand.builder().id("entry-1").userId("employee-1").ticketId(ticketId)
                .startedAt(STARTED_AT).durationSeconds(7200L).build();
    }

    private AuditCall deleteTimeEntryCall(Supplier<Optional<TimeEntry>> find) {
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(true);
        apiServiceAudit.deleteTimeEntry("entry-1", find, () -> true);
        return runCall();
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
