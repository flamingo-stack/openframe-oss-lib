package com.openframe.data.nats.osupdate;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.rmm.model.OsUpdateInstallMessage;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.dispatch.DeliveryRefresher;
import com.openframe.delivery.track.DeliveryTracker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallWithdrawalServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String POLICY_ID = "policy-1";
    private static final String SKIPPED = "update-a:1";
    private static final String KEPT = "update-b:1";
    private static final String REASON = "the policy is turned off";
    private static final Instant START_BEFORE = Instant.parse("2026-12-24T01:00:00Z");

    @Mock private OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private DeliveryTracker deliveryTracker;
    @Mock private DeliveryRefresher deliveryRefresher;
    @Mock private TenantIdProvider tenantIdProvider;
    @InjectMocks private OsUpdateInstallWithdrawalService osUpdateInstallWithdrawalService;

    @Test
    void withdrawOfPolicy_commandsOfThePolicyAndOfATechnician_onlyThoseOfThePolicyCancelled() {
        // setup
        OsUpdateInstallRequestDevice policyCommand = command("request-policy", List.of(SKIPPED));
        OsUpdateInstallRequestDevice technicianCommand = command("request-technician", List.of(KEPT));
        technicianCommand.setRequestedBy("user-1");
        List<String> machineIds = List.of(MACHINE_ID);
        when(osUpdateInstallRequestDeviceRepository.findByStatusAndMachineIdIn(
                OsUpdateInstallRequestDeviceStatus.SENT, machineIds))
                .thenReturn(List.of(policyCommand, technicianCommand));

        // execution
        osUpdateInstallWithdrawalService.withdrawOfPolicy(machineIds, REASON);

        // verifications
        verify(deliveryTracker)
                .cancelUndelivered(DeliveryType.OS_UPDATE_INSTALL, "request-policy", MACHINE_ID, REASON);
        verifyNoMoreInteractions(deliveryTracker);
    }

    @Test
    void withdrawOfPolicy_noDevice_nothingRead() {
        // execution
        osUpdateInstallWithdrawalService.withdrawOfPolicy(List.of(), REASON);

        // verifications
        verifyNoInteractions(osUpdateInstallRequestDeviceRepository, deliveryTracker);
    }

    @Test
    void withdrawSkipped_commandOfTheSkippedUpdateOnly_cancelled() {
        // setup
        sent(command("request-1", List.of(SKIPPED)));

        // execution
        osUpdateInstallWithdrawalService.withdrawSkipped(List.of(SKIPPED));

        // verifications
        verify(deliveryTracker).cancelUndelivered(
                DeliveryType.OS_UPDATE_INSTALL, "request-1", MACHINE_ID, "the updates were skipped");
        verifyNoInteractions(deliveryRefresher);
    }

    @Test
    void withdrawSkipped_commandOfOtherUpdatesToo_goesOnWithThoseAndTheRestartOfThePolicy() {
        // setup
        OsUpdateInstallRequestDevice sentCommand = command("request-1", List.of(SKIPPED, KEPT));
        sentCommand.setStartBefore(START_BEFORE);
        sent(sentCommand);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(DeviceOsState.builder().osUpdatePolicyId(POLICY_ID).build()));
        when(osUpdatePolicyRepository.findByTenantIdAndId(TENANT_ID, POLICY_ID)).thenReturn(Optional.of(
                OsUpdatePolicy.builder().restartDeadlineSeconds(604_800L).restartCountdownSeconds(300).build()));
        OsUpdateInstallMessage expected = OsUpdateInstallMessage.builder()
                .requestId("request-1")
                .identifiers(List.of(KEPT))
                .restartDeadlineSeconds(604_800L)
                .restartCountdownSeconds(300)
                .startBefore(START_BEFORE)
                .build();
        when(deliveryRefresher.refresh(DeliveryType.OS_UPDATE_INSTALL, "request-1", MACHINE_ID, expected))
                .thenReturn(true);

        // execution
        osUpdateInstallWithdrawalService.withdrawSkipped(List.of(SKIPPED));

        // verifications
        assertThat(sentCommand.getIdentifiers()).containsExactly(KEPT);
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        verifyNoInteractions(deliveryTracker);
    }

    @Test
    void withdrawSkipped_deviceTookTheCommandAlready_commandKeptAsItWasTaken() {
        // setup
        OsUpdateInstallRequestDevice takenCommand = command("request-1", List.of(SKIPPED, KEPT));
        sent(takenCommand);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());
        when(deliveryRefresher.refresh(eq(DeliveryType.OS_UPDATE_INSTALL), eq("request-1"), eq(MACHINE_ID), any()))
                .thenReturn(false);

        // execution
        osUpdateInstallWithdrawalService.withdrawSkipped(List.of(SKIPPED));

        // verifications
        assertThat(takenCommand.getIdentifiers()).containsExactly(SKIPPED, KEPT);
        verify(osUpdateInstallRequestDeviceRepository, never()).save(any());
    }

    private void sent(OsUpdateInstallRequestDevice sentCommand) {
        when(osUpdateInstallRequestDeviceRepository.findByStatusAndIdentifiersIn(
                OsUpdateInstallRequestDeviceStatus.SENT, List.of(SKIPPED))).thenReturn(List.of(sentCommand));
    }

    private static OsUpdateInstallRequestDevice command(String requestId, List<String> identifiers) {
        return OsUpdateInstallRequestDevice.builder()
                .requestId(requestId)
                .machineId(MACHINE_ID)
                .identifiers(identifiers)
                .status(OsUpdateInstallRequestDeviceStatus.SENT)
                .build();
    }
}
