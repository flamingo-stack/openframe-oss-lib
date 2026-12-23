package com.openframe.delivery.audit;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.delivery.MachineDeliveryRollout;
import com.openframe.data.document.device.Machine;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryAuditTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String TARGET_ID = "openframe-client";
    private static final String TENANT_ID = "tenant-1";
    private static final String PARENT_EVENT_ID = "event-parent";
    private static final String ROOT_EVENT_ID = "event-root";
    private static final String ERROR = "unknown command";
    private static final String REASON = "the reason of this failure";
    private static final AuditActor DEVICE = AuditActor.fromAgent(MACHINE_ID, List.of(), TENANT_ID);
    private static final AuditActor SWEEP = AuditActor.system("delivery-sweep");
    private static final AuditActor ROLLOUT = AuditActor.system("delivery-rollout");
    private static final Answer<?> RUNS_THE_WORK = call -> call.<AuditedWork<?, ?>>getArgument(1).run();

    @Mock private AuditRecorder auditRecorder;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private DeliveryFailureReason deliveryFailureReason;

    @Captor private ArgumentCaptor<AuditEntry> entryCaptor;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;

    @InjectMocks private DeliveryAudit deliveryAudit;

    @Test
    void recordDone_noError_successOfTheDeviceUnderTheEventThatSentTheCommand() {
        // setup
        contextOf(DEVICE);

        // execution
        deliveryAudit.recordDone(delivery(DeliveryType.CLIENT_UNINSTALL), null);

        // verifications
        assertThat(entryRecordedBy(DEVICE))
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::getTargetId,
                        AuditEntry::getTenantId, AuditEntry::getDetails)
                .containsExactly(AuditOutcome.SUCCESS, null, MACHINE_ID, TENANT_ID, Map.of(
                        "deliveryType", DeliveryType.CLIENT_UNINSTALL,
                        "requestId", TARGET_ID));
    }

    @Test
    void recordDone_deviceAnsweredWithAnError_refusedAsNotSupported() {
        // setup
        contextOf(DEVICE);

        // execution
        deliveryAudit.recordDone(delivery(DeliveryType.OS_UPDATE_INSTALL), ERROR);

        // verifications
        assertThat(entryRecordedBy(DEVICE))
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AuditOutcome.REFUSED, "the device does not support this command");
    }

    @Test
    void recordDone_osUpdateInstallTakenByTheDevice_nothingStoredBeforeItsResult() {
        // execution
        deliveryAudit.recordDone(delivery(DeliveryType.OS_UPDATE_INSTALL), null);

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @ParameterizedTest
    @EnumSource(value = DeliveryType.class,
            names = {"SCRIPT_SCHEDULE", "PACKAGE_UPDATE", "PACKAGE_ADOPT", "REMOTE_ACCESS_REQUEST"})
    void recordDone_typeWithItsOwnResultEvent_nothingStoredTwice(DeliveryType type) {
        // execution
        deliveryAudit.recordDone(delivery(type), null);

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordDone_restartWithNoEventBehindIt_questionToTheUserNotStored() {
        // setup
        MachineDelivery prompt = delivery(DeliveryType.OS_UPDATE_RESTART);
        prompt.setParentEventId(null);

        // execution
        deliveryAudit.recordDone(prompt, null);

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordDone_restartOrderedByAnEvent_stored() {
        // setup
        contextOf(DEVICE);

        // execution
        deliveryAudit.recordDone(delivery(DeliveryType.OS_UPDATE_RESTART), null);

        // verifications
        assertThat(entryRecordedBy(DEVICE).getOutcome()).isEqualTo(AuditOutcome.SUCCESS);
    }

    @Test
    void recordReportedFailure_agentError_failureOfTheDevice() {
        // setup
        contextOf(DEVICE);
        when(deliveryFailureReason.of(DeliveryFailure.AGENT_ERROR, DeliveryType.CLIENT_UNINSTALL)).thenReturn(REASON);

        // execution
        deliveryAudit.recordReportedFailure(delivery(DeliveryType.CLIENT_UNINSTALL));

        // verifications
        assertThat(entryRecordedBy(DEVICE))
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AuditOutcome.FAILURE, REASON);
    }

    @Test
    void recordGivenUp_deviceNeverAnswered_failureOfTheSweepNotOfTheDevice() {
        // setup
        contextOf(SWEEP);
        MachineDelivery delivery = delivery(DeliveryType.CLIENT_UNINSTALL);
        delivery.setFailure(DeliveryFailure.OFFLINE);
        when(deliveryFailureReason.of(DeliveryFailure.OFFLINE, DeliveryType.CLIENT_UNINSTALL)).thenReturn(REASON);

        // execution
        deliveryAudit.recordGivenUp(delivery);

        // verifications
        assertThat(entryRecordedBy(SWEEP))
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AuditOutcome.FAILURE, REASON);
    }

    @Test
    void runDelivery_machineOfARollout_storedUnderTheRolloutOnlyWhenTheCommandWasTaken() {
        // setup
        contextOf(ROLLOUT);
        when(auditRecorder.runInContext(eq(linkedContextOf(ROLLOUT)), any(AuditedWork.class)))
                .thenAnswer(RUNS_THE_WORK);
        when(auditRecorder.runAsSystemJob(eq("CLIENT_UNINSTALL:openframe-client:mach-42"), any(AuditedWork.class)))
                .thenAnswer(RUNS_THE_WORK);
        MachineDeliveryRollout rollout = MachineDeliveryRollout.builder()
                .type(DeliveryType.CLIENT_UNINSTALL)
                .targetId(TARGET_ID)
                .tenantId(TENANT_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);

        // execution
        deliveryAudit.runDelivery(rollout, machine, () -> true);

        // verifications
        verify(auditedMethodRunner).run(callCaptor.capture(), any(AuditedWork.class));
        assertThat(callCaptor.getValue().storeIf()).accepts(true).rejects(false);
    }

    private void contextOf(AuditActor actor) {
        when(auditRecorder.context(actor)).thenReturn(new AuditContext(actor, null, null));
    }

    private AuditEntry entryRecordedBy(AuditActor actor) {
        verify(auditRecorder).record(entryCaptor.capture(), eq(linkedContextOf(actor)));
        return entryCaptor.getValue();
    }

    private static AuditContext linkedContextOf(AuditActor actor) {
        return new AuditContext(actor, null, PARENT_EVENT_ID, ROOT_EVENT_ID);
    }

    private static MachineDelivery delivery(DeliveryType type) {
        return MachineDelivery.builder()
                .type(type)
                .targetId(TARGET_ID)
                .machineId(MACHINE_ID)
                .tenantId(TENANT_ID)
                .parentEventId(PARENT_EVENT_ID)
                .rootEventId(ROOT_EVENT_ID)
                .build();
    }
}
