package com.openframe.data.nats.delivery.route;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditSystemActor;
import com.openframe.data.document.clientconfiguration.ClientFeatureFlag;
import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.toolagent.IntegratedToolAgent;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static com.openframe.data.document.audit.AuditAction.DEVICE_CLIENT_UPDATE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_FEATURE_FLAGS_SET;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.document.audit.AuditTargetType.TOOL_AGENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.answerVoid;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NatsAuditTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String TENANT_ID = "tenant-1";
    private static final String REQUEST_ID = "request-1";
    private static final String POLICY_ID = "policy-1";
    private static final String PARENT_EVENT_ID = "event-parent";
    private static final String ROOT_EVENT_ID = "event-root";
    private static final Map<String, Object> DETAILS = Map.of("version", "1.5.40");
    private static final OpenFrameClientConfiguration CONFIGURATION =
            OpenFrameClientConfiguration.builder().version("1.5.40").build();
    private static final BooleanSupplier DISPATCH = () -> true;
    private static final Runnable RESTART = () -> { };
    private static final Answer<?> RUNS_THE_WORK = call -> call.<AuditedWork<?, ?>>getArgument(1).run();
    private static final Answer<Void> RUNS_THE_ACTION =
            answerVoid((Object _, Runnable action) -> action.run());

    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private AuditRecorder auditRecorder;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks private NatsAudit natsAudit;

    @Test
    void updateClient_dispatched_recordsNoRefusal() {
        when(auditedMethodRunner.runWhenChanged(DEVICE_CLIENT_UPDATE, DEVICE, MACHINE_ID, DETAILS, DISPATCH))
                .thenReturn(true);

        boolean sent = natsAudit.updateClient(MACHINE_ID, CONFIGURATION, DISPATCH);

        assertThat(sent).isTrue();
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void updateClient_notDispatchedToTheMachine_recordsThatItsAgentCannotReceiveIt() {
        when(auditedMethodRunner.runWhenChanged(DEVICE_CLIENT_UPDATE, DEVICE, MACHINE_ID, DETAILS, DISPATCH))
                .thenReturn(false);

        boolean sent = natsAudit.updateClient(MACHINE_ID, CONFIGURATION, DISPATCH);

        assertThat(sent).isFalse();
        assertThat(recordedEntry())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::targetTypeOrDefault, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(DEVICE_CLIENT_UPDATE, AuditOutcome.REFUSED,
                        "the device's agent cannot receive this command", DEVICE, MACHINE_ID, DETAILS);
    }

    @Test
    void updateClient_notDispatchedToEveryMachine_recordsAFailureForNoDevice() {
        when(auditedMethodRunner.runWhenChanged(DEVICE_CLIENT_UPDATE, DEVICE, null, DETAILS, DISPATCH))
                .thenReturn(false);

        natsAudit.updateClient(null, CONFIGURATION, DISPATCH);

        assertThat(recordedEntry())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::getTargetId)
                .containsExactly(AuditOutcome.FAILURE,
                        "this command is not available for all devices at once, so it was sent to no device", null);
    }

    @ParameterizedTest
    @CsvSource({"false, DEVICE_TOOL_AGENT_INSTALL", "true, DEVICE_TOOL_AGENT_REINSTALL"})
    void installToolAgent_reinstallFlag_sentUnderItsAction(boolean reinstall, AuditAction action) {
        // setup
        IntegratedToolAgent toolAgent = new IntegratedToolAgent();
        toolAgent.setKey("fleetmdm-agent");
        when(auditedMethodRunner.run(callCaptor.capture(), any())).thenReturn(true);

        // execution
        boolean sent = natsAudit.installToolAgent(MACHINE_ID, toolAgent, reinstall, DISPATCH);

        // verifications
        assertThat(sent).isTrue();
        AuditCall call = callCaptor.getValue();
        assertThat(call.action()).isEqualTo(action);
        assertThat(call.targetNameOf().apply(true)).isEqualTo("fleetmdm-agent");
        assertThat(call.deviceIdOf().apply(true)).isEqualTo(MACHINE_ID);
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void installToolAgent_notDispatched_recordsTheRefusalOfTheAgentOnTheDevice() {
        // setup
        IntegratedToolAgent toolAgent = new IntegratedToolAgent();
        toolAgent.setKey("fleetmdm-agent");
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(false);

        // execution
        boolean sent = natsAudit.installToolAgent(MACHINE_ID, toolAgent, false, DISPATCH);

        // verifications
        assertThat(sent).isFalse();
        assertThat(recordedEntry())
                .extracting(AuditEntry::getOutcome, AuditEntry::targetTypeOrDefault, AuditEntry::getTargetName,
                        AuditEntry::getDeviceId)
                .containsExactly(AuditOutcome.REFUSED, TOOL_AGENT, "fleetmdm-agent", MACHINE_ID);
    }

    @Test
    void setFeatureFlags_flagsInAnyOrder_storedSortedSoTheSameFlagsCountAsUnchanged() {
        // setup
        Map<String, ClientFeatureFlag> flags = new LinkedHashMap<>();
        flags.put("zeta", ClientFeatureFlag.builder().enabled(false).build());
        flags.put("alpha", ClientFeatureFlag.builder().enabled(true).minVersion("1.6.0").build());
        Map<String, Object> details = Map.of("flags", List.of("alpha:true:1.6.0", "zeta:false"));
        when(auditedMethodRunner.runWhenChanged(DEVICE_FEATURE_FLAGS_SET, DEVICE, MACHINE_ID, details, DISPATCH))
                .thenReturn(true);

        // execution
        boolean sent = natsAudit.setFeatureFlags(MACHINE_ID, flags, DISPATCH);

        // verifications
        assertThat(sent).isTrue();
    }

    @Test
    void rollOutToolAgent_newVersion_updateForNoDeviceStoredByTheRollout() {
        // setup
        IntegratedToolAgent toolAgent = new IntegratedToolAgent();
        toolAgent.setKey("fleetmdm-agent");
        toolAgent.setVersion("1.5.40");
        jobRuns(AuditSystemActor.TOOL_AGENT_UPDATE_ROLLOUT, "fleetmdm-agent:1.5.40");
        when(auditedMethodRunner.run(callCaptor.capture(), any())).thenReturn(true);

        // execution
        natsAudit.rollOutToolAgent(toolAgent, DISPATCH);

        // verifications
        AuditCall call = callCaptor.getValue();
        assertThat(call.action()).isEqualTo(AuditAction.DEVICE_TOOL_AGENT_UPDATE);
        assertThat(call.deviceIdOf().apply(true)).isNull();
        assertThat(call.detailsOf().apply(true)).isEqualTo(DETAILS);
    }

    @Test
    void rollOutClientUpdate_newVersion_updateForNoDeviceStoredByTheRollout() {
        // setup
        jobRuns(AuditSystemActor.CLIENT_UPDATE_ROLLOUT, "1.5.40");
        when(auditedMethodRunner.runWhenChanged(DEVICE_CLIENT_UPDATE, DEVICE, null, DETAILS, DISPATCH))
                .thenReturn(true);

        // execution
        natsAudit.rollOutClientUpdate(CONFIGURATION, DISPATCH);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(DEVICE_CLIENT_UPDATE, DEVICE, null, DETAILS, DISPATCH);
    }

    @Test
    void rollOutFeatureFlags_notDispatchedToEveryMachine_falseAndAFailureStored() {
        // setup
        Map<String, ClientFeatureFlag> flags = Map.of("alpha", ClientFeatureFlag.builder().enabled(false).build());
        Map<String, Object> details = Map.of("flags", List.of("alpha:false"));
        jobRuns(AuditSystemActor.CLIENT_FEATURE_FLAGS_ROLLOUT, "alpha:false");
        when(auditedMethodRunner.runWhenChanged(DEVICE_FEATURE_FLAGS_SET, DEVICE, null, details, DISPATCH))
                .thenReturn(false);

        // execution
        boolean sent = natsAudit.rollOutFeatureFlags(flags, DISPATCH);

        // verifications
        assertThat(sent).isFalse();
        assertThat(recordedEntry())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getDetails)
                .containsExactly(DEVICE_FEATURE_FLAGS_SET, AuditOutcome.FAILURE, details);
    }

    @Test
    void installOsUpdatesOfPolicy_oneDevice_storedForThatDeviceWithoutACount() {
        // setup
        policyJobRuns();

        // execution
        natsAudit.installOsUpdatesOfPolicy(policy(), Set.of(MACHINE_ID), () -> null);

        // verifications
        AuditCall call = installCall();
        assertThat(call.targetIdBeforeCall().get()).isEqualTo(MACHINE_ID);
        assertThat(call.detailsOf().apply(sentTo(1)))
                .containsEntry("osUpdatePolicyId", POLICY_ID)
                .containsEntry("requestId", REQUEST_ID)
                .containsEntry("deviceCount", null);
    }

    @Test
    void installOsUpdatesOfPolicy_sendFailed_failureStillNamesThePolicy() {
        // setup
        policyJobRuns();

        // execution
        natsAudit.installOsUpdatesOfPolicy(policy(), Set.of(MACHINE_ID, "mach-43"), () -> null);

        // verifications
        assertThat(installCall().detailsOf().apply(null)).isEqualTo(Map.of("osUpdatePolicyId", POLICY_ID));
    }

    @Test
    void installOsUpdatesOfPolicy_severalDevices_storedForNoDeviceWithTheCountThatGotIt() {
        // setup
        policyJobRuns();
        OsUpdateInstallDispatch dispatch = sentTo(2);
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(dispatch);

        // execution
        OsUpdateInstallDispatch returned =
                natsAudit.installOsUpdatesOfPolicy(policy(), Set.of(MACHINE_ID, "mach-43", "mach-44"), () -> null);

        // verifications
        assertThat(returned).isSameAs(dispatch);
        AuditCall call = installCall();
        assertThat(call.targetIdBeforeCall().get()).isNull();
        assertThat(call.detailsOf().apply(dispatch)).containsEntry("deviceCount", 2);
    }

    @Test
    void installOsUpdatesOfPolicy_commandReachedNoDevice_notStored() {
        // setup
        policyJobRuns();

        // execution
        natsAudit.installOsUpdatesOfPolicy(policy(), Set.of(MACHINE_ID), () -> null);

        // verifications
        assertThat(installCall().storeIf()).accepts(sentTo(1)).rejects(sentTo(0));
    }

    @Test
    void recordInstallWindowPassed_commandOfAPolicy_failureOfThePolicyJobUnderTheEventThatSentIt() {
        // setup
        AuditActor policyJob = AuditActor.system(AuditSystemActor.OS_UPDATE_POLICY_INSTALL);
        when(auditRecorder.context(policyJob)).thenReturn(new AuditContext(policyJob, null, null));
        OsUpdateInstallRequestDevice command = OsUpdateInstallRequestDevice.builder()
                .requestId(REQUEST_ID)
                .machineId(MACHINE_ID)
                .tenantId(TENANT_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();

        // execution
        natsAudit.recordInstallWindowPassed(command);

        // verifications
        assertThat(entryRecordedBy(policyJob))
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::getTargetId, AuditEntry::getTenantId)
                .containsExactly(AuditOutcome.FAILURE,
                        "the device did not receive the command before its install window ended", MACHINE_ID, TENANT_ID);
    }

    @Test
    void recordRestartDropped_deviceStillOn_failureOfTheDeviceUnderTheEventThatOrderedIt() {
        // setup
        AuditActor device = AuditActor.fromAgent(MACHINE_ID, List.of(), TENANT_ID);
        when(auditRecorder.context(device)).thenReturn(new AuditContext(device, null, null));
        MachineDelivery restart = MachineDelivery.builder()
                .type(DeliveryType.OS_UPDATE_RESTART)
                .targetId(REQUEST_ID)
                .machineId(MACHINE_ID)
                .tenantId(TENANT_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();

        // execution
        natsAudit.recordRestartDropped(restart);

        // verifications
        assertThat(entryRecordedBy(device))
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::getTargetId)
                .containsExactly(AuditOutcome.FAILURE, "the device did not restart in time", MACHINE_ID);
    }

    @Test
    void askToRestart_insideAnotherEvent_questionSentWithNoEventBehindIt() {
        // setup
        AuditActor actor = AuditActor.system();
        when(auditRecorder.context()).thenReturn(new AuditContext(actor, null, PARENT_EVENT_ID, ROOT_EVENT_ID));
        Runnable question = () -> { };

        // execution
        natsAudit.askToRestart(question);

        // verifications
        verify(auditRecorder).runInContext(new AuditContext(actor, null, null), question);
    }

    @Test
    void restartNow_userClickedRestart_restartOfTheDeviceItself() {
        // setup
        AuditActor device = AuditActor.fromAgent(MACHINE_ID, List.of(), TENANT_ID);
        contextRuns(new AuditContext(device, null, null));
        DeviceOsState deviceOsState = DeviceOsState.builder().machineId(MACHINE_ID).tenantId(TENANT_ID).build();

        // execution
        natsAudit.restartNow(deviceOsState, REQUEST_ID, RESTART);

        // verifications
        AuditCall call = restartCall();
        assertThat(call.targetIdBeforeCall().get()).isEqualTo(MACHINE_ID);
        assertThat(call.detailsOf().apply(null)).isEqualTo(Map.of("requestId", REQUEST_ID));
    }

    @Test
    void restartAtDeadline_deadlinePassed_restartOfTheDeadlineJobWithTheMomentItWasDue() {
        // setup
        AuditActor deadlineJob = AuditActor.system(AuditSystemActor.OS_UPDATE_RESTART_DEADLINE);
        contextRuns(new AuditContext(deadlineJob, null, null));
        doAnswer(RUNS_THE_ACTION).when(auditRecorder).runAsSystemJob(eq(REQUEST_ID), any(Runnable.class));
        Instant deadlineAt = Instant.parse("2026-12-20T10:00:00Z");

        // execution
        natsAudit.restartAtDeadline(MACHINE_ID, REQUEST_ID, deadlineAt, RESTART);

        // verifications
        AuditCall call = restartCall();
        assertThat(call.targetIdBeforeCall().get()).isEqualTo(MACHINE_ID);
        assertThat(call.detailsOf().apply(null))
                .isEqualTo(Map.of(
                        "requestId", REQUEST_ID,
                        "startAt", deadlineAt));
    }

    private void contextRuns(AuditContext actorContext) {
        when(auditRecorder.context(actorContext.actor())).thenReturn(actorContext);
        doAnswer(RUNS_THE_ACTION).when(auditRecorder).runInContext(eq(actorContext), any(Runnable.class));
    }

    private AuditCall restartCall() {
        verify(auditedMethodRunner).runWithoutResult(callCaptor.capture(), eq(RESTART));
        return callCaptor.getValue();
    }

    private void policyJobRuns() {
        jobRuns(AuditSystemActor.OS_UPDATE_POLICY_INSTALL, POLICY_ID);
    }

    private void jobRuns(AuditSystemActor systemActor, String jobKey) {
        AuditActor job = AuditActor.system(systemActor);
        AuditContext jobContext = new AuditContext(job, null, null);
        when(auditRecorder.context(job)).thenReturn(jobContext);
        when(auditRecorder.runInContext(eq(jobContext), any(AuditedWork.class)))
                .thenAnswer(RUNS_THE_WORK);
        when(auditRecorder.runAsSystemJob(eq(jobKey), any(AuditedWork.class)))
                .thenAnswer(RUNS_THE_WORK);
    }

    private AuditCall installCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any(AuditedWork.class));
        return callCaptor.getValue();
    }

    private AuditEntry entryRecordedBy(AuditActor actor) {
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        AuditContext actorContext = new AuditContext(actor, null, PARENT_EVENT_ID, ROOT_EVENT_ID);
        verify(auditRecorder).record(entry.capture(), eq(actorContext));
        return entry.getValue();
    }

    private static OsUpdatePolicy policy() {
        return OsUpdatePolicy.builder().id(POLICY_ID).build();
    }

    private static OsUpdateInstallDispatch sentTo(int deviceCount) {
        return OsUpdateInstallDispatch.builder().requestId(REQUEST_ID).deviceCount(deviceCount).build();
    }

    private AuditEntry recordedEntry() {
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).record(entry.capture());
        return entry.getValue();
    }
}
