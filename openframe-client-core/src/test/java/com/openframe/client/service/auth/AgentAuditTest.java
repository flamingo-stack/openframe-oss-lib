package com.openframe.client.service.auth;

import com.openframe.audit.ActionOutcome;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditOutcomeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.client.dto.agent.AgentRegistrationRequest;
import com.openframe.client.dto.agent.AgentRegistrationResponse;
import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.agentkey.AgentKeyResponse;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static com.openframe.core.exception.ErrorCode.CLIENT_SECRET_INVALID;
import static com.openframe.data.document.audit.AuditAction.DEVICE_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_ORGANIZATION_CHANGE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER_FAIL;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_DEVICES_REMOVE;
import static com.openframe.data.document.audit.AuditAction.TAG_CREATE;
import static com.openframe.data.document.audit.AuditAction.TAG_UPDATE;
import static com.openframe.data.document.audit.AuditActorType.DEVICE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentAuditTest {

    private static final String MACHINE_ID = "mach-7";
    private static final RegistrationCredential.TenantKey TENANT_KEY =
            new RegistrationCredential.TenantKey("enrollment-key-1");
    private static final RegistrationCredential.Ticket TICKET =
            new RegistrationCredential.Ticket("ticket-1", "code-1", "org-of-the-ticket", "admin-1");
    private static final AgentKeyResponse LOG_KEY =
            new AgentKeyResponse("log-key", Instant.parse("2026-03-01T10:00:00Z"));

    @Mock private AuditRecorder auditRecorder;
    @Mock private AuditOutcomeResolver outcomeResolver;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Captor private ArgumentCaptor<Map<String, Object>> detailsCaptor;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @Captor private ArgumentCaptor<AuditEntry> entryCaptor;
    @InjectMocks private AgentAudit audit;

    private Object fetched;

    @Test
    void register_tagsAssigned_storesThem() {
        runnerRunsTheRegistration();

        audit.register(MACHINE_ID, TENANT_KEY, request(), registration -> {
            registration.tagsAssigned(List.of("env"));
            return null;
        });

        assertThat(registrationDetails()).containsEntry("tags", List.of("env"));
    }

    @Test
    void register_everyTagValueRefused_storesNoTags() {
        runnerRunsTheRegistration();

        audit.register(MACHINE_ID, TENANT_KEY, request(), registration -> {
            registration.tagsAssigned(List.of());
            return null;
        });

        assertThat(registrationDetails()).doesNotContainKey("tags");
    }

    @Test
    void register_withUserId_storesTheClaimedUser() {
        AgentRegistrationRequest request = request();
        request.setUserId("installer-1");

        audit.register(MACHINE_ID, TENANT_KEY, request, _ -> null);

        assertThat(registrationDetails()).containsEntry("claimedUserId", "installer-1");
    }

    @Test
    void register_blankUserId_storesNoClaimedUser() {
        AgentRegistrationRequest request = request();
        request.setUserId(" ");

        audit.register(MACHINE_ID, TENANT_KEY, request, _ -> null);

        assertThat(registrationDetails()).doesNotContainKey("claimedUserId");
    }

    @Test
    void register_unknownOrganization_storesTheClaimedOne() {
        runnerRunsTheRegistration();

        audit.register(MACHINE_ID, TENANT_KEY, request(), registration -> {
            registration.organizationResolved("org-1", "default-org");
            return null;
        });

        assertThat(registrationDetails()).containsEntry("claimedOrganizationId", "org-1");
    }

    @Test
    void register_knownOrganization_storesNoClaimedOne() {
        runnerRunsTheRegistration();

        audit.register(MACHINE_ID, TENANT_KEY, request(), registration -> {
            registration.organizationResolved("org-1", "org-1");
            return null;
        });

        assertThat(registrationDetails()).doesNotContainKey("claimedOrganizationId");
    }

    @Test
    void register_ticket_auditDetailsCarryTheCodeAndTicketIdsNotAKeyId() {
        audit.register(MACHINE_ID, TICKET, request(), _ -> null);

        assertThat(registrationDetails())
                .containsEntry("installCodeId", "code-1")
                .containsEntry("registrationTicketId", "ticket-1")
                .doesNotContainKey("enrollmentKeyId");
    }

    @Test
    void register_tenantKey_auditDetailsCarryTheKeyIdOnly() {
        audit.register(MACHINE_ID, TENANT_KEY, request(), _ -> null);

        assertThat(registrationDetails())
                .containsEntry("enrollmentKeyId", "enrollment-key-1")
                .doesNotContainKey("installCodeId")
                .doesNotContainKey("registrationTicketId");
    }

    @Test
    void reinstall_ticket_auditDetailsCarryTheCodeAndTicketIdsNotAKeyId() {
        deviceContextRunsTheReinstall();

        audit.reinstall(MACHINE_ID, List.of("AGENT"), TICKET, request(), _ -> null);

        assertThat(capturedCall().detailsFromResult().apply(null))
                .containsEntry("installCodeId", "code-1")
                .containsEntry("registrationTicketId", "ticket-1")
                .doesNotContainKey("enrollmentKeyId");
    }

    @Test
    void reinstall_unknownOrganization_storesTheClaimedOne() {
        deviceContextRunsTheReinstall();
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenAnswer(call -> call.<AuditedWork<?, ?>>getArgument(1).run());

        audit.reinstall(MACHINE_ID, List.of("AGENT"), TENANT_KEY, request(), registration -> {
            registration.organizationResolved("org-1", "default-org");
            return null;
        });

        assertThat(capturedCall().detailsFromResult().apply(null)).containsEntry("claimedOrganizationId", "org-1");
    }

    @Test
    void reinstall_deviceRecordUnchanged_isStillRecorded() {
        deviceContextRunsTheReinstall();
        AgentRegistrationResponse response = new AgentRegistrationResponse(MACHINE_ID, "agent_" + MACHINE_ID, "secret");

        audit.reinstall(MACHINE_ID, List.of("AGENT"), TENANT_KEY, request(), _ -> response);

        assertThat(capturedCall().storeIfUnchanged().test(response)).isTrue();
    }

    @Test
    void recordRegistrationRefused_reinstall_recordsTheRefusalWithTheClaimedDevice() {
        audit.recordRegistrationRefused(DEVICE_REGISTER_FAIL, MACHINE_ID, "Invalid initial key", request());

        verify(auditRecorder).recordOnce(entryCaptor.capture(), anyString());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(DEVICE_REGISTER_FAIL, AuditOutcome.REFUSED, "Invalid initial key", MACHINE_ID,
                        Map.of("request", "reinstall", "claimedHostname", "test-hostname",
                                "claimedOrganizationId", "org-1"));
    }

    @Test
    void recordRegistrationRefused_register_recordsTheRefusalBeforeAnyMachineExists() {
        audit.recordRegistrationRefused(DEVICE_REGISTER_FAIL, null, "Invalid initial key", request());

        verify(auditRecorder).recordOnce(entryCaptor.capture(), anyString());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId)
                .containsExactly(DEVICE_REGISTER_FAIL, null);
    }

    @Test
    void recordRegistrationRefused_register_refusesOncePerClaimedHost() {
        audit.recordRegistrationRefused(DEVICE_REGISTER_FAIL, null, "Invalid initial key", request());

        verify(auditRecorder).recordOnce(any(AuditEntry.class), eq("register:org-1:test-hostname"));
    }

    @Test
    void recordRegistrationRefused_unknownMachine_refusesOncePerDevice() {
        audit.recordRegistrationRefused(DEVICE_AUTH_FAIL, MACHINE_ID, "Unknown machine", request());

        verify(auditRecorder).recordOnce(any(AuditEntry.class), eq("reinstall:" + MACHINE_ID));
    }

    @Test
    void recordOrganizationChange_anotherOrganization_recordsTheChange() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setOrganizationId("new-org");

        audit.recordOrganizationChange(machine, "old-org");

        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getOrganizationId,
                        AuditEntry::getChanges)
                .containsExactly(DEVICE_ORGANIZATION_CHANGE, MACHINE_ID, "new-org",
                        Map.of("organizationId", new AuditChange("old-org", "new-org")));
    }

    @Test
    void recordTagValuesAdded_storedTagGetsANewValue_recordsTheUpdate() {
        Tag tag = Tag.builder().id("tag-env").key("env").entityType(TagEntityType.DEVICE)
                .values(List.of("prod", "staging")).build();

        audit.recordTagValuesAdded(tag, List.of("prod"));

        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetName,
                        AuditEntry::getDetails, AuditEntry::getChanges)
                .containsExactly(TAG_UPDATE, "tag-env", "env", Map.of("entityType", TagEntityType.DEVICE),
                        Map.of("values", new AuditChange(List.of("prod"), List.of("prod", "staging"))));
    }

    @Test
    void recordTagCreated_tagTheTenantLacks_recordsTheCreation() {
        Tag saved = Tag.builder().id("tag-env").key("env").entityType(TagEntityType.DEVICE)
                .values(List.of("prod")).build();

        audit.recordTagCreated(saved, "env");

        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetId,
                        AuditEntry::getTargetName, AuditEntry::getDetails)
                .containsExactly(TAG_CREATE, AuditOutcome.SUCCESS, "tag-env", "env",
                        Map.of("entityType", TagEntityType.DEVICE, "key", "env", "values", List.of("prod")));
    }

    @Test
    void recordSecretRefused_wrongSecret_recordsTheRefusalOnTheDeviceOncePerRoute() {
        InvalidClientSecretException failure =
                new InvalidClientSecretException(CLIENT_SECRET_INVALID, "Invalid client secret");

        audit.recordSecretRefused(MACHINE_ID, "uninstall", failure);

        ArgumentCaptor<AuditEntry.AuditEntryBuilder> entry = ArgumentCaptor.forClass(AuditEntry.AuditEntryBuilder.class);
        verify(auditRecorder).recordOnce(entry.capture(), same(failure), eq("uninstall:mach-7"));
        assertThat(entry.getValue().build())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(DEVICE_AUTH_FAIL, MACHINE_ID, Map.of("request", "uninstall"));
    }

    @Test
    void recordTokenFailure_agentClient_recordsTheOutcomeAgainstItsMachineOncePerClient() {
        IllegalArgumentException failure = new IllegalArgumentException("Invalid client secret");
        when(outcomeResolver.ofFailure(failure)).thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Invalid client secret"));

        audit.recordTokenFailure("agent_mach-7", "client_credentials", failure);

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).recordOnce(entry.capture(), eq("client_credentials:agent_mach-7"));
        assertThat(entry.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(DEVICE_AUTH_FAIL, AuditOutcome.REFUSED, "Invalid client secret", "mach-7",
                        Map.of("request", "token", "grantType", "client_credentials"));
    }

    @Test
    void recordTokenFailure_noClient_recordsWithoutAMachineOncePerGrant() {
        IllegalArgumentException failure = new IllegalArgumentException("Malformed token");
        when(outcomeResolver.ofFailure(failure)).thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Malformed token"));

        audit.recordTokenFailure(null, "refresh_token", failure);

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).recordOnce(entry.capture(), eq("refresh_token:-"));
        assertThat(entry.getValue().getTargetId()).isNull();
    }

    @Test
    void recordTokenFailure_expiredRefreshToken_recordsRefusedWithTheTokenMessage() {
        JwtValidationException failure = new JwtValidationException("Jwt expired at 2026-11-16T10:00:00Z",
                List.of(new OAuth2Error("invalid_token")));

        audit.recordTokenFailure("agent_mach-7", "refresh_token", failure);

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).recordOnce(entry.capture(), eq("refresh_token:agent_mach-7"));
        assertThat(entry.getValue())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AuditOutcome.REFUSED, "Jwt expired at 2026-11-16T10:00:00Z");
    }

    @Test
    void recordTokenFailure_signingTheTokenFails_recordsTheResolvedFailure() {
        JwtEncodingException failure = new JwtEncodingException("Failed to select a JWK signing key");
        when(outcomeResolver.ofFailure(failure)).thenReturn(new ActionOutcome(AuditOutcome.FAILURE, "JwtEncodingException"));

        audit.recordTokenFailure("agent_mach-7", "refresh_token", failure);

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).recordOnce(entry.capture(), eq("refresh_token:agent_mach-7"));
        assertThat(entry.getValue())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AuditOutcome.FAILURE, "JwtEncodingException");
    }

    @Test
    void viewLogKey_keyTheDeviceHasNotFetched_storesTheView() {
        deviceAsksForTheLogKey();

        audit.viewLogKey(() -> LOG_KEY, (machineId, _) -> MACHINE_ID.equals(machineId));

        assertThat(capturedCall().storeIf().test(fetched)).isTrue();
    }

    @Test
    void viewLogKey_keyTheDeviceAlreadyFetched_storesNoView() {
        deviceAsksForTheLogKey();

        audit.viewLogKey(() -> LOG_KEY, (_, _) -> false);

        assertThat(capturedCall().storeIf().test(fetched)).isFalse();
    }

    @Test
    void uninstall_activeMachine_runsAsTheDeviceWithItsLoginClientRoles() {
        audit.uninstall(MACHINE_ID, List.of("AGENT"), "tenant-1", () -> { });

        ArgumentCaptor<AuditActor> actor = ArgumentCaptor.forClass(AuditActor.class);
        verify(auditRecorder).context(actor.capture());
        assertThat(actor.getValue())
                .extracting(AuditActor::type, AuditActor::id, AuditActor::roles, AuditActor::tokenTenantId)
                .containsExactly(DEVICE, MACHINE_ID, List.of("AGENT"), "tenant-1");
    }

    @Test
    void recordScheduleRemovals_deviceRemovedFromSchedules_recordsTheRemovals() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);

        audit.recordScheduleRemovals(new LifecycleChange(machine, List.of("schedule-1"), List.of()));

        ArgumentCaptor<List<AuditEntry>> entries = ArgumentCaptor.captor();
        verify(auditRecorder).recordAll(entries.capture());
        assertThat(entries.getValue())
                .singleElement()
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId)
                .containsExactly(SCRIPT_SCHEDULE_DEVICES_REMOVE, "schedule-1");
    }

    private static AgentRegistrationRequest request() {
        AgentRegistrationRequest request = new AgentRegistrationRequest();
        request.setHostname("test-hostname");
        request.setOrganizationId("org-1");
        return request;
    }

    private void runnerRunsTheRegistration() {
        when(auditedMethodRunner.run(eq(DEVICE_REGISTER), eq(MACHINE_ID), any(), any(Supplier.class)))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(3).get());
    }

    private Map<String, Object> registrationDetails() {
        verify(auditedMethodRunner).run(eq(DEVICE_REGISTER), eq(MACHINE_ID), detailsCaptor.capture(), any(Supplier.class));
        return detailsCaptor.getValue();
    }

    private void deviceContextRunsTheReinstall() {
        when(auditRecorder.runInContext(any(),
                ArgumentMatchers.<AuditedWork<AgentRegistrationResponse, RuntimeException>>any()))
                .thenAnswer(call -> call.<AuditedWork<?, ?>>getArgument(1).run());
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }

    private void deviceAsksForTheLogKey() {
        AuditActor device = AuditActor.fromAgent(MACHINE_ID, List.of("AGENT"), "tenant-1");
        when(auditRecorder.context()).thenReturn(new AuditContext(device, null, null));
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenAnswer(call -> {
            AuditedWork<?, ?> work = call.getArgument(1);
            fetched = work.run();
            return fetched;
        });
    }

}
