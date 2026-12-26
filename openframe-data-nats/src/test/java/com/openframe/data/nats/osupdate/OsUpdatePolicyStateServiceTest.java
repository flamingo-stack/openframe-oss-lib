package com.openframe.data.nats.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.delivery.OsUpdatePolicyStateDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.dispatch.DeliveryHandOffFailedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OsUpdatePolicyStateServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String ENABLED_POLICY_ID = "policy-enabled";
    private static final String DISABLED_POLICY_ID = "policy-disabled";

    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private TenantIdProvider tenantIdProvider;
    @Captor private ArgumentCaptor<Collection<OsUpdatePolicyStateDeliverySeed>> sentSeeds;
    @InjectMocks private OsUpdatePolicyStateService osUpdatePolicyStateService;

    @BeforeEach
    void setUp() {
        OsUpdatePolicy enabledPolicy = OsUpdatePolicy.builder().id(ENABLED_POLICY_ID).enabled(true).build();
        OsUpdatePolicy disabledPolicy = OsUpdatePolicy.builder().id(DISABLED_POLICY_ID).enabled(false).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(enabledPolicy, disabledPolicy));
    }

    @Test
    void sendToDevices_devicesOfAnEnabledADisabledAndNoPolicy_onlyTheEnabledOneIsOn() {
        // setup
        List<String> machineIds = List.of("machine-1", "machine-2", "machine-3");
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, machineIds)).thenReturn(List.of(
                deviceOsState("machine-1", ENABLED_POLICY_ID, false),
                deviceOsState("machine-2", DISABLED_POLICY_ID, true),
                deviceOsState("machine-3", null, true)));

        // execution
        osUpdatePolicyStateService.sendToDevices(machineIds);

        // verifications
        verify(deliveryRouter).dispatchAll(sentSeeds.capture());
        assertThat(sentSeeds.getValue())
                .extracting(OsUpdatePolicyStateDeliverySeed::getMachineId,
                        OsUpdatePolicyStateDeliverySeed::isAutoUpdateByPolicy)
                .containsExactly(tuple("machine-1", true), tuple("machine-2", false), tuple("machine-3", false));
    }

    @Test
    void sendToDevices_agentReportedTheSameState_sentAnyway() {
        // setup
        List<String> machineIds = List.of("machine-1");
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, machineIds))
                .thenReturn(List.of(deviceOsState("machine-1", null, false)));

        // execution
        osUpdatePolicyStateService.sendToDevices(machineIds);

        // verifications
        verify(deliveryRouter).dispatchAll(sentSeeds.capture());
        assertThat(sentSeeds.getValue()).hasSize(1);
    }

    @Test
    void sendToDevices_agentThatDoesNotKnowTheState_nothingSent() {
        // setup
        List<String> machineIds = List.of("machine-1");
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, machineIds))
                .thenReturn(List.of(deviceOsState("machine-1", ENABLED_POLICY_ID, null)));

        // execution
        osUpdatePolicyStateService.sendToDevices(machineIds);

        // verifications
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void sendToDevices_noDevice_nothingReadOrSent() {
        // execution
        osUpdatePolicyStateService.sendToDevices(List.of());

        // verifications
        verifyNoInteractions(deviceOsStateRepository, deliveryRouter);
    }

    @Test
    void sendToDevices_handOffFailed_notThrown() {
        // setup
        List<String> machineIds = List.of("machine-1");
        DeliveryHandOffFailedException handOffFailed =
                new DeliveryHandOffFailedException(machineIds, new IllegalStateException("Kafka is down"));
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, machineIds))
                .thenReturn(List.of(deviceOsState("machine-1", ENABLED_POLICY_ID, false)));
        when(deliveryRouter.dispatchAll(any())).thenThrow(handOffFailed);

        // execution and verifications
        assertThatCode(() -> osUpdatePolicyStateService.sendToDevices(machineIds)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "none", value = {
            "policy-enabled, false, true", "policy-disabled, true, false", "none, true, false"})
    void sendIfReportedStateDiffers_agentHoldsAnother_theRightOneSent(
            String osUpdatePolicyId, boolean reported, boolean expected) {
        // setup
        DeviceOsState reportedState = deviceOsState("machine-1", osUpdatePolicyId, reported);

        // execution
        osUpdatePolicyStateService.sendIfReportedStateDiffers(reportedState);

        // verifications
        verify(deliveryRouter).dispatchAll(sentSeeds.capture());
        assertThat(sentSeeds.getValue())
                .extracting(OsUpdatePolicyStateDeliverySeed::getMachineId,
                        OsUpdatePolicyStateDeliverySeed::isAutoUpdateByPolicy)
                .containsExactly(tuple("machine-1", expected));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "none", value = {
            "policy-enabled, true", "policy-disabled, false", "none, false", "policy-enabled, none", "none, none"})
    void sendIfReportedStateDiffers_sameStateOrAgentThatDoesNotKnowIt_nothingSent(
            String osUpdatePolicyId, Boolean reported) {
        // setup
        DeviceOsState reportedState = deviceOsState("machine-1", osUpdatePolicyId, reported);

        // execution
        osUpdatePolicyStateService.sendIfReportedStateDiffers(reportedState);

        // verifications
        verifyNoInteractions(deliveryRouter);
    }

    private static DeviceOsState deviceOsState(String machineId, String osUpdatePolicyId, Boolean autoUpdateByPolicy) {
        return DeviceOsState.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .osUpdatePolicyId(osUpdatePolicyId)
                .autoUpdateByPolicy(autoUpdateByPolicy)
                .build();
    }
}
