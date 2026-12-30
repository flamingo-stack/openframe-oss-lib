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
import com.openframe.client.service.auth.AgentAudit.AutoUpdateOrder;
import com.openframe.client.service.auth.AgentAudit.SentRuns;
import com.openframe.client.service.installer.InstallerTicketService.IssuedTicket;
import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.agentkey.AgentKeyResponse;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditSystemActor;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.software.PackageAutoUpdatePolicy;
import com.openframe.data.document.rmm.software.PackageUpdateRequest;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareBundle;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditConstants;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.delivery.audit.DeliveryFailureReason;
import org.apache.commons.lang3.function.TriConsumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.DEVICE_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_CLIENT_SECRET_REPLACE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_DELIVERY_END;
import static com.openframe.data.document.audit.AuditAction.DEVICE_PACKAGE_MANAGER_INSTALL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER_FAIL;
import static com.openframe.data.document.audit.AuditAction.EXECUTION_END;
import static com.openframe.data.document.audit.AuditAction.EXECUTION_EXPIRE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_RUN;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_INSTALL;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_RUN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.AdditionalAnswers.answerVoid;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentAuditTest {

    private static final String MACHINE_ID = "mach-7";
    private static final String TENANT_ID = "tenant-1";
    private static final String CREATOR_ID = "user-1";
    private static final String PARENT_EVENT_ID = "event-parent";
    private static final String ROOT_EVENT_ID = "event-root";
    private static final AuditActor SCHEDULE_JOB =
            AuditActor.system(AuditSystemActor.SCRIPT_SCHEDULE_FIRE, CREATOR_ID);
    private static final AuditActor SOFTWARE_SCHEDULE_JOB =
            AuditActor.system(AuditSystemActor.SOFTWARE_SCHEDULE_FIRE, CREATOR_ID);
    private static final AuditActor DEVICE = AuditActor.fromAgent(MACHINE_ID, List.of(), TENANT_ID);
    private static final Map<String, Object> OS_UPDATE_DETAILS = Map.of(
            "deliveryType", DeliveryType.OS_UPDATE_INSTALL,
            "requestId", "request-1",
            "osUpdateId", "update-1");
    private static final Runnable AUTO_UPDATE = () -> { };
    private static final Answer<?> RUNS_THE_WORK = call -> call.<AuditedWork<?, ?>>getArgument(1).run();
    private static final Answer<Void> RUNS_THE_ACTION =
            answerVoid((Object _, Runnable action) -> action.run());
    private static final RegistrationCredential.TenantKey TENANT_KEY =
            new RegistrationCredential.TenantKey("enrollment-key-1");
    private static final AgentKeyResponse LOG_KEY =
            new AgentKeyResponse("log-key", Instant.parse("2026-03-01T10:00:00Z"));

    @Mock private AuditRecorder auditRecorder;
    @Mock private AuditOutcomeResolver outcomeResolver;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private DeliveryFailureReason deliveryFailureReason;
    @Captor private ArgumentCaptor<Map<String, Object>> detailsCaptor;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @Captor private ArgumentCaptor<AuditEntry> entryCaptor;
    @Captor private ArgumentCaptor<List<AuditEntry>> entriesCaptor;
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
                .thenAnswer(RUNS_THE_WORK);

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

    @Test
    void sentRunsMerge_sameDeviceInSeveralRuns_everyValueOnce() {
        // setup
        SentRuns first = new SentRuns(List.of(MACHINE_ID), List.of("execution-1"), List.of("script-1"));
        SentRuns second = new SentRuns(List.of(MACHINE_ID, "mach-8"), List.of("execution-2"), List.of("script-1"));

        // execution
        SentRuns merged = SentRuns.merge(List.of(first, second));

        // verifications
        assertThat(merged).isEqualTo(new SentRuns(List.of(MACHINE_ID, "mach-8"),
                List.of("execution-1", "execution-2"), List.of("script-1")));
    }

    @Test
    void runScriptSchedule_sentToOneOfItsDevices_storedForThatDevice() {
        // setup
        contextOf(SCHEDULE_JOB);
        jobRunsItsWork();
        SentRuns sent = new SentRuns(List.of(MACHINE_ID), List.of("execution-1"), List.of("script-1"));

        // execution
        audit.runScriptSchedule(schedule(), List.of(MACHINE_ID, "mach-8"), () -> sent);

        // verifications
        AuditCall call = capturedCall();
        assertThat(call.storeIf().test(sent)).isTrue();
        assertThat(call.deviceIdOf().apply(sent)).isEqualTo(MACHINE_ID);
        assertThat(call.detailsOf().apply(sent)).isEqualTo(Map.of(
                "machineIds", List.of(MACHINE_ID),
                "executionIds", List.of("execution-1"),
                "scriptIds", List.of("script-1")));
        verify(auditRecorder, never()).recordOnce(any(), any(), any(), any());
    }

    @Test
    void runSoftwareSchedule_sentToItsDevices_storedWithTheActionAndThePackages() {
        // setup
        contextOf(SOFTWARE_SCHEDULE_JOB);
        jobRunsItsWork();
        SentRuns sent = new SentRuns(List.of(MACHINE_ID, "mach-8"), List.of("execution-1"), List.of("firefox"));

        // execution
        audit.runSoftwareSchedule(softwareSchedule(), List.of(MACHINE_ID, "mach-8"), () -> sent);

        // verifications
        AuditCall call = capturedCall();
        assertThat(call.action()).isEqualTo(SOFTWARE_SCHEDULE_RUN);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("schedule-2");
        assertThat(call.deviceIdOf().apply(sent)).isNull();
        assertThat(call.detailsOf().apply(sent)).isEqualTo(Map.of(
                "softwareAction", SoftwareAction.INSTALL,
                "machineIds", List.of(MACHINE_ID, "mach-8"),
                "executionIds", List.of("execution-1"),
                "packages", List.of("firefox")));
    }

    @Test
    void installPackageManager_scriptSent_storedForTheDeviceWithItsRun() {
        // setup
        contextOf(AuditActor.system(AuditSystemActor.PACKAGE_MANAGER_BOOTSTRAP));
        jobRunsItsWork();
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setTenantId(TENANT_ID);

        // execution
        String executionId =
                audit.installPackageManager(machine, PackageManagerType.CHOCO, "script-1", () -> "execution-1");

        // verifications
        assertThat(executionId).isEqualTo("execution-1");
        AuditCall call = capturedCall();
        assertThat(call.action()).isEqualTo(DEVICE_PACKAGE_MANAGER_INSTALL);
        assertThat(call.targetNameOf().apply(executionId)).isEqualTo("CHOCO");
        assertThat(call.deviceIdOf().apply(executionId)).isEqualTo(MACHINE_ID);
        assertThat(call.tenantIdOf().apply(executionId)).isEqualTo(TENANT_ID);
        assertThat(call.detailsOf().apply(executionId)).isEqualTo(Map.of("executionIds", List.of("execution-1")));
    }

    @Test
    void runScriptSchedule_nothingSent_refusedOnceAndTheRunItselfNotStored() {
        // setup
        AuditContext scheduleContext = contextOf(SCHEDULE_JOB);
        jobRunsItsWork();

        // execution
        audit.runScriptSchedule(schedule(), List.of(MACHINE_ID, "mach-8"), SentRuns::none);

        // verifications
        assertThat(capturedCall().storeIf().test(SentRuns.none())).isFalse();
        verify(auditRecorder).recordOnce(entryCaptor.capture(), eq("schedule-1"), eq(scheduleContext),
                eq(AuditConstants.ONCE_WINDOW));
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetId, AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(SCRIPT_SCHEDULE_RUN, AuditOutcome.REFUSED,
                        "the schedule has no script that can run on its devices", "schedule-1", null,
                        Map.of("machineIds", List.of(MACHINE_ID, "mach-8")));
    }

    @Test
    void recordScheduleMissed_severalDevicesNotOnlineInTime_oneFailurePerDevice() {
        // setup
        contextRuns(contextOf(SCHEDULE_JOB));

        // execution
        audit.recordScheduleMissed(schedule(), List.of(MACHINE_ID, "mach-8"));

        // verifications
        String reason = "the device was not online in time for the run";
        assertThat(entriesRecorded())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetId, AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(
                        tuple(SCRIPT_SCHEDULE_RUN, AuditOutcome.FAILURE, reason, "schedule-1", MACHINE_ID,
                                Map.of("machineIds", List.of(MACHINE_ID))),
                        tuple(SCRIPT_SCHEDULE_RUN, AuditOutcome.FAILURE, reason, "schedule-1", "mach-8",
                                Map.of("machineIds", List.of("mach-8"))));
    }

    @Test
    void recordScheduleMissed_softwareSchedule_failureNamesTheActionOfTheSchedule() {
        // setup
        contextRuns(contextOf(SOFTWARE_SCHEDULE_JOB));

        // execution
        audit.recordScheduleMissed(softwareSchedule(), List.of(MACHINE_ID));

        // verifications
        assertThat(entriesRecorded())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(tuple(SOFTWARE_SCHEDULE_RUN, "schedule-2", Map.of(
                        "softwareAction", SoftwareAction.INSTALL,
                        "machineIds", List.of(MACHINE_ID))));
    }

    @Test
    void sendBundle_noPackageForTheDevice_refusedUnderTheEventThatOrderedTheBundle() {
        // setup
        AuditActor bundleJob = AuditActor.system(AuditSystemActor.SOFTWARE_BUNDLE_DISPATCH, CREATOR_ID);
        contextOf(bundleJob);
        jobRunsItsWork();
        SoftwareBundle bundle = SoftwareBundle.builder()
                .id("bundle-1")
                .tenantId(TENANT_ID)
                .action(SoftwareAction.INSTALL)
                .packages(List.of(SoftwareBundlePackage.builder().packageName("firefox").build()))
                .createdBy(CREATOR_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();

        // execution
        audit.sendBundle(bundle, MACHINE_ID, SentRuns::none);

        // verifications
        assertThat(capturedCall().storeIf().test(SentRuns.none())).isFalse();
        assertThat(entryRecordedIn(childContextOf(bundleJob)))
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetName, AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(SOFTWARE_INSTALL, AuditOutcome.REFUSED,
                        "no package of the bundle can be sent to the device", "firefox", MACHINE_ID,
                        Map.of("bundleIds", List.of("bundle-1")));
    }

    @Test
    void orderAutoUpdate_oneDevice_storedForThatDevice() {
        // setup
        contextOf(AuditActor.system(AuditSystemActor.PACKAGE_AUTO_UPDATE));
        autoUpdateJobRuns();

        // execution
        audit.orderAutoUpdate(autoUpdateOf(List.of(MACHINE_ID)), AUTO_UPDATE);

        // verifications
        AuditCall call = autoUpdateCall();
        assertThat(call.deviceIdOf().apply(null)).isEqualTo(MACHINE_ID);
        assertThat(call.detailsOf().apply(null)).containsEntry("machineIds", null);
    }

    @Test
    void orderAutoUpdate_severalDevices_storedForNoDeviceWithTheirList() {
        // setup
        contextOf(AuditActor.system(AuditSystemActor.PACKAGE_AUTO_UPDATE));
        autoUpdateJobRuns();

        // execution
        audit.orderAutoUpdate(autoUpdateOf(List.of(MACHINE_ID, "mach-8")), AUTO_UPDATE);

        // verifications
        AuditCall call = autoUpdateCall();
        assertThat(call.deviceIdOf().apply(null)).isNull();
        assertThat(call.detailsOf().apply(null)).containsEntry("machineIds", List.of(MACHINE_ID, "mach-8"));
    }

    @Test
    void recordAutoUpdateTurnedOff_policyOfOnePackage_namesItAsTheTarget() {
        // setup
        AuditActor autoUpdate = AuditActor.system(AuditSystemActor.PACKAGE_AUTO_UPDATE);
        contextOf(autoUpdate);
        PackageAutoUpdatePolicy policy = PackageAutoUpdatePolicy.builder()
                .softwareId("title-7")
                .packageName("cmatrix")
                .machineId(MACHINE_ID)
                .build();
        PackageUpdateRequest request = PackageUpdateRequest.builder()
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();

        // execution
        audit.recordAutoUpdateTurnedOff(policy, request);

        // verifications
        assertThat(entryRecordedIn(childContextOf(autoUpdate)))
                .extracting(AuditEntry::getTargetName, AuditEntry::getDeviceId)
                .containsExactly("cmatrix", MACHINE_ID);
    }

    @Test
    void recordRunDeliveryFailed_deviceReportedTheError_endReportedByTheDevice() {
        // setup
        contextOf(DEVICE);
        when(deliveryFailureReason.of(DeliveryFailure.AGENT_ERROR, DeliveryType.SCRIPT_SCHEDULE))
                .thenReturn("reported by the device");

        // execution
        audit.recordRunDeliveryFailed(run(), DeliveryType.SCRIPT_SCHEDULE, DeliveryFailure.AGENT_ERROR);

        // verifications
        assertThat(entryRecordedIn(childContextOf(DEVICE)))
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(EXECUTION_END, AuditOutcome.FAILURE, "reported by the device");
    }

    @Test
    void recordRunDeliveryFailed_noAnswerFromTheDevice_expiredByTheSweep() {
        // setup
        AuditActor sweep = AuditActor.system(AuditSystemActor.DELIVERY_SWEEP, CREATOR_ID);
        contextOf(sweep);
        when(deliveryFailureReason.of(DeliveryFailure.TIMEOUT, DeliveryType.SCRIPT_SCHEDULE))
                .thenReturn("no answer");

        // execution
        audit.recordRunDeliveryFailed(run(), DeliveryType.SCRIPT_SCHEDULE, DeliveryFailure.TIMEOUT);

        // verifications
        assertThat(entryRecordedIn(childContextOf(sweep)))
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(EXECUTION_EXPIRE, AuditOutcome.FAILURE, "no answer");
    }

    @Test
    void recordRunSuperseded_newerRequestTookOver_failureReportedByTheDevice() {
        // setup
        contextOf(DEVICE);

        // execution
        audit.recordRunSuperseded(run());

        // verifications
        assertThat(entryRecordedIn(childContextOf(DEVICE)))
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(EXECUTION_END, AuditOutcome.FAILURE, "a newer update request replaced this one");
    }

    @Test
    void recordRunNotSupported_oldAgent_refusedByTheDevice() {
        // setup
        contextOf(DEVICE);

        // execution
        audit.recordRunNotSupported(run());

        // verifications
        assertThat(entryRecordedIn(childContextOf(DEVICE)))
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(EXECUTION_END, AuditOutcome.REFUSED, "the device does not support this command");
    }

    @Test
    void recordRunExpired_silentCommand_failureOfTheWatchdogForTheTechnician() {
        // setup
        AuditActor watchdog = AuditActor.system(AuditSystemActor.COMMAND_EXECUTION_WATCHDOG, CREATOR_ID);
        contextOf(watchdog);
        CommandExecution command = CommandExecution.builder()
                .id("command-1")
                .initiatedBy(CREATOR_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();

        // execution
        audit.recordRunExpired(command, AuditSystemActor.COMMAND_EXECUTION_WATCHDOG, "no answer");

        // verifications
        assertThat(entryRecordedIn(childContextOf(watchdog)))
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetId)
                .containsExactly(EXECUTION_EXPIRE, AuditOutcome.FAILURE, "no answer", "command-1");
    }

    @Test
    void recordForcedUpdateNotDelivered_deviceOffline_failureOfTheSweepOnThatDevice() {
        // setup
        AuditActor sweep = AuditActor.system(AuditSystemActor.DELIVERY_SWEEP, CREATOR_ID);
        contextOf(sweep);
        when(deliveryFailureReason.of(DeliveryFailure.OFFLINE, DeliveryType.PACKAGE_UPDATE)).thenReturn("offline");
        PackageUpdateRequest request = PackageUpdateRequest.builder()
                .tenantId(TENANT_ID)
                .initiatedBy(CREATOR_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();

        // execution
        audit.recordForcedUpdateNotDelivered(request, MACHINE_ID, "request-1", DeliveryFailure.OFFLINE);

        // verifications
        assertThat(entryRecordedIn(childContextOf(sweep)))
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(DEVICE_DELIVERY_END, AuditOutcome.FAILURE, "offline", MACHINE_ID, Map.of(
                        "deliveryType", DeliveryType.PACKAGE_UPDATE,
                        "requestId", "request-1"));
    }

    @ParameterizedTest
    @MethodSource("osUpdateAnswers")
    void recordOsUpdateAnswer_deviceAnswersForOneUpdate_storedOncePerCommandDeviceAndUpdate(
            TriConsumer<AgentAudit, OsUpdateInstallRequestDevice, String> answer, AuditOutcome outcome, String reason) {
        // setup
        contextOf(DEVICE);

        // execution
        answer.accept(audit, osUpdateCommand(), "update-1");

        // verifications
        verify(auditRecorder).recordOnce(entryCaptor.capture(), eq("request-1:mach-7:update-1"),
                eq(childContextOf(DEVICE)), eq(AuditConstants.ONCE_WINDOW));
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(DEVICE_DELIVERY_END, outcome, reason, MACHINE_ID, OS_UPDATE_DETAILS);
    }

    @Test
    void recordOsUpdateUnanswered_deviceSilentTillTheTimeout_failureOfTheSweepForTheTechnician() {
        // setup
        AuditActor sweep = AuditActor.system(AuditSystemActor.OS_UPDATE_INSTALL_SWEEP, CREATOR_ID);
        contextOf(sweep);

        // execution
        audit.recordOsUpdateUnanswered(osUpdateCommand(), "update-1", Duration.ofMinutes(90));

        // verifications
        assertThat(entryRecordedIn(childContextOf(sweep)))
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getDetails)
                .containsExactly(DEVICE_DELIVERY_END, AuditOutcome.FAILURE, "No answer in 90 minutes",
                        OS_UPDATE_DETAILS);
    }

    static Stream<Arguments> osUpdateAnswers() {
        return Stream.of(
                osUpdateAnswer(AgentAudit::recordOsUpdateInstalled, AuditOutcome.SUCCESS, null),
                osUpdateAnswer(AgentAudit::recordOsUpdateFailed, AuditOutcome.FAILURE,
                        "the device could not install the update"),
                osUpdateAnswer(AgentAudit::recordOsUpdateNotStarted, AuditOutcome.FAILURE,
                        "the device did not start the install"),
                osUpdateAnswer(AgentAudit::recordOsUpdateFailedAtRestart, AuditOutcome.FAILURE,
                        "the update failed during the device's restart"));
    }

    private static Arguments osUpdateAnswer(TriConsumer<AgentAudit, OsUpdateInstallRequestDevice, String> answer,
                                            AuditOutcome outcome, String reason) {
        return Arguments.of(answer, outcome, reason);
    }

    private static OsUpdateInstallRequestDevice osUpdateCommand() {
        return OsUpdateInstallRequestDevice.builder()
                .requestId("request-1")
                .machineId(MACHINE_ID)
                .tenantId(TENANT_ID)
                .requestedBy(CREATOR_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();
    }

    private static AgentRegistrationRequest request() {
        AgentRegistrationRequest request = new AgentRegistrationRequest();
        request.setHostname("test-hostname");
        request.setOrganizationId("org-1");
        return request;
    }

    private AuditContext contextOf(AuditActor actor) {
        AuditContext actorContext = new AuditContext(actor, null, null);
        when(auditRecorder.context(actor)).thenReturn(actorContext);
        return actorContext;
    }

    private static AuditContext childContextOf(AuditActor actor) {
        return new AuditContext(actor, null, PARENT_EVENT_ID, ROOT_EVENT_ID);
    }

    private void jobRunsItsWork() {
        when(auditRecorder.runInContext(any(), any(AuditedWork.class)))
                .thenAnswer(RUNS_THE_WORK);
        when(auditRecorder.runAsSystemJob(any(), any(AuditedWork.class)))
                .thenAnswer(RUNS_THE_WORK);
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenAnswer(RUNS_THE_WORK);
    }

    private void autoUpdateJobRuns() {
        doAnswer(RUNS_THE_ACTION).when(auditRecorder).runInContext(any(), any(Runnable.class));
        doAnswer(RUNS_THE_ACTION).when(auditRecorder).runAsSystemJob(eq("execution-1"), any(Runnable.class));
    }

    private AuditCall autoUpdateCall() {
        verify(auditedMethodRunner).runWithoutResult(callCaptor.capture(), eq(AUTO_UPDATE));
        return callCaptor.getValue();
    }

    private static AutoUpdateOrder autoUpdateOf(List<String> machineIds) {
        return new AutoUpdateOrder(TENANT_ID, "execution-1", "Google.Chrome", "1.2.3", machineIds);
    }

    private void contextRuns(AuditContext actorContext) {
        doAnswer(RUNS_THE_ACTION).when(auditRecorder).runInContext(eq(actorContext), any(Runnable.class));
    }

    private List<AuditEntry> entriesRecorded() {
        verify(auditRecorder).recordAll(entriesCaptor.capture());
        return entriesCaptor.getValue();
    }

    private AuditEntry entryRecordedIn(AuditContext actorContext) {
        verify(auditRecorder).record(entryCaptor.capture(), eq(actorContext));
        return entryCaptor.getValue();
    }

    private static ScheduleScript schedule() {
        ScheduleScript schedule = new ScheduleScript();
        schedule.setId("schedule-1");
        schedule.setTenantId(TENANT_ID);
        schedule.setCreatedBy(CREATOR_ID);
        return schedule;
    }

    private static SoftwareSchedule softwareSchedule() {
        return SoftwareSchedule.builder()
                .id("schedule-2")
                .tenantId(TENANT_ID)
                .createdBy(CREATOR_ID)
                .action(SoftwareAction.INSTALL)
                .build();
    }

    private static ScriptExecution run() {
        return ScriptExecution.builder()
                .id("run-1")
                .executionId("execution-1")
                .scriptId("script-1")
                .machineId(MACHINE_ID)
                .tenantId(TENANT_ID)
                .initiatedBy(CREATOR_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();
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
                .thenAnswer(RUNS_THE_WORK);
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
