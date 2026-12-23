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
import com.openframe.client.service.installer.InstallerTicketService.IssuedTicket;
import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.agentkey.AgentKeyResponse;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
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

import static com.openframe.data.document.audit.AuditAction.DEVICE_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_CLIENT_SECRET_REPLACE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER_FAIL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentAuditTest {

    private static final String MACHINE_ID = "mach-7";
    private static final RegistrationCredential.TenantKey TENANT_KEY =
            new RegistrationCredential.TenantKey("enrollment-key-1");
    private static final AgentKeyResponse LOG_KEY =
            new AgentKeyResponse("log-key", Instant.parse("2026-03-01T10:00:00Z"));

    @Mock private AuditRecorder auditRecorder;
    @Mock private AuditOutcomeResolver outcomeResolver;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Captor private ArgumentCaptor<Map<String, Object>> detailsCaptor;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks private AgentAudit audit;

    private Object fetched;

    @Test
    void issueRegistrationTicket_issued_storesTheTicketAndThePlatform() {
        // setup
        InstallCode installCode = new InstallCode();
        installCode.setId("code-1");
        IssuedTicket issued = new IssuedTicket(installCode, "ticket-1", null);

        // execution
        audit.issueRegistrationTicket("windows", "10.0.0.1", () -> issued);

        // verifications
        assertThat(capturedCall().detailsOf().apply(issued))
                .isEqualTo(Map.of("registrationTicketId", "ticket-1", "platform", "windows"));
    }

    @Test
    void issueRegistrationTicket_refused_keepsOnlyThePlatform() {
        // execution
        audit.issueRegistrationTicket("windows", "10.0.0.1", () -> null);

        // verifications
        assertThat(capturedCall().detailsOf().apply(null)).isEqualTo(Map.of("platform", "windows"));
    }

    @Test
    void register_tagsAssigned_storesThem() {
        // setup
        runnerRunsTheRegistration();

        // execution
        audit.register(MACHINE_ID, TENANT_KEY, request(), registration -> {
            registration.tagsAssigned(List.of("env"));
            return null;
        });

        // verifications
        assertThat(registrationDetails()).containsEntry("tags", List.of("env"));
    }

    @Test
    void register_everyTagValueRefused_storesNoTags() {
        // setup
        runnerRunsTheRegistration();

        // execution
        audit.register(MACHINE_ID, TENANT_KEY, request(), registration -> {
            registration.tagsAssigned(List.of());
            return null;
        });

        // verifications
        assertThat(registrationDetails()).doesNotContainKey("tags");
    }

    @Test
    void register_withUserId_storesTheClaimedUser() {
        // setup
        AgentRegistrationRequest request = request();
        request.setUserId("installer-1");

        // execution
        audit.register(MACHINE_ID, TENANT_KEY, request, _ -> null);

        // verifications
        assertThat(registrationDetails()).containsEntry("claimedUserId", "installer-1");
    }

    @Test
    void register_blankUserId_storesNoClaimedUser() {
        // setup
        AgentRegistrationRequest request = request();
        request.setUserId(" ");

        // execution
        audit.register(MACHINE_ID, TENANT_KEY, request, _ -> null);

        // verifications
        assertThat(registrationDetails()).doesNotContainKey("claimedUserId");
    }

    @Test
    void register_unknownOrganization_storesTheClaimedOne() {
        // setup
        runnerRunsTheRegistration();

        // execution
        audit.register(MACHINE_ID, TENANT_KEY, request(), registration -> {
            registration.organizationResolved("org-1", "default-org");
            return null;
        });

        // verifications
        assertThat(registrationDetails()).containsEntry("claimedOrganizationId", "org-1");
    }

    @Test
    void register_knownOrganization_storesNoClaimedOne() {
        // setup
        runnerRunsTheRegistration();

        // execution
        audit.register(MACHINE_ID, TENANT_KEY, request(), registration -> {
            registration.organizationResolved("org-1", "org-1");
            return null;
        });

        // verifications
        assertThat(registrationDetails()).doesNotContainKey("claimedOrganizationId");
    }

    @Test
    void reinstall_unknownOrganization_storesTheClaimedOne() {
        // setup
        deviceContextRunsTheReinstall();
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenAnswer(call -> call.<AuditedWork<?, ?>>getArgument(1).run());

        // execution
        audit.reinstall(MACHINE_ID, List.of("AGENT"), TENANT_KEY, request(), registration -> {
            registration.organizationResolved("org-1", "default-org");
            return null;
        });

        // verifications
        assertThat(capturedCall().detailsOf().apply(null)).containsEntry("claimedOrganizationId", "org-1");
    }

    @Test
    void replaceClientSecret_secretReplaced_storedForTheDeviceThoughTheMachineIsUnchanged() {
        // setup
        Runnable replace = () -> { };

        // execution
        audit.replaceClientSecret(MACHINE_ID, replace);

        // verifications
        verify(auditedMethodRunner).runWithoutResult(callCaptor.capture(), eq(replace));
        AuditCall call = callCaptor.getValue();
        assertThat(call.action()).isEqualTo(DEVICE_CLIENT_SECRET_REPLACE);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo(MACHINE_ID);
        assertThat(call.storeIfUnchanged().test(null)).isTrue();
    }

    @Test
    void recordRegistrationRefused_register_refusesOncePerClaimedHost() {
        // execution
        audit.recordRegistrationRefused(DEVICE_REGISTER_FAIL, null, "Invalid initial key", request());

        // verifications
        verify(auditRecorder).recordOnce(any(AuditEntry.class), eq("register:org-1:test-hostname"));
    }

    @Test
    void recordRegistrationRefused_unknownMachine_refusesOncePerDevice() {
        // execution
        audit.recordRegistrationRefused(DEVICE_AUTH_FAIL, MACHINE_ID, "Unknown machine", request());

        // verifications
        verify(auditRecorder).recordOnce(any(AuditEntry.class), eq("reinstall:" + MACHINE_ID));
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
                        Map.of("via", "token", "grantType", "client_credentials"));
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
        // setup
        deviceAsksForTheLogKey();

        // execution
        audit.viewLogKey(() -> LOG_KEY, (machineId, _) -> MACHINE_ID.equals(machineId));

        // verifications
        assertThat(capturedCall().storeIf().test(fetched)).isTrue();
    }

    @Test
    void viewLogKey_keyTheDeviceAlreadyFetched_storesNoView() {
        // setup
        deviceAsksForTheLogKey();

        // execution
        audit.viewLogKey(() -> LOG_KEY, (_, _) -> false);

        // verifications
        assertThat(capturedCall().storeIf().test(fetched)).isFalse();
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
