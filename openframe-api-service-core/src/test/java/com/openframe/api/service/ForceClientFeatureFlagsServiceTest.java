package com.openframe.api.service;

import com.openframe.data.repository.device.MachineRepository;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.nats.delivery.route.DeviceCommandSender;
import com.openframe.data.nats.delivery.route.NatsAudit;
import com.openframe.api.dto.force.request.ForceClientFeatureFlagsRequest;
import com.openframe.api.dto.force.response.ForceAgentStatus;
import com.openframe.api.dto.force.response.ForceClientFeatureFlagsResponse;
import com.openframe.api.dto.force.response.ForceClientFeatureFlagsResponseItem;
import com.openframe.data.document.clientconfiguration.ClientFeatureFlag;
import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.delivery.ClientFeatureFlagsDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.service.OpenFrameClientConfigurationService;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.spec.DeliveryAudience;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ForceClientFeatureFlagsServiceTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String OTHER_MACHINE_ID = "mach-43";
    private static final Map<String, ClientFeatureFlag> FLAGS = Map.of("delivery-tool-installation", new ClientFeatureFlag(true, "1.6.0"));

    @Mock private OpenFrameClientConfigurationService clientConfigurationService;
    @Mock private DeliveryProperties deliveryProperties;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private NatsAudit natsAudit;
    @Captor private ArgumentCaptor<ClientFeatureFlagsDeliverySeed> seedCaptor;
    private ForceClientFeatureFlagsService service;

    private ForceClientFeatureFlagsRequest request;

    @BeforeEach
    void setUp() {
        service = new ForceClientFeatureFlagsService(new MachineScopeGuard(mock(MachineRepository.class)), clientConfigurationService, deliveryProperties,
                new DeviceCommandSender(deliveryRouter, natsAudit));
        request = new ForceClientFeatureFlagsRequest();
        request.setMachineIds(List.of(MACHINE_ID, OTHER_MACHINE_ID));
    }

    @Test
    void process_typeOnTheEngine_currentFlagsSentToEachMachine() {
        // setup
        sendsThroughTheRouter();
        when(deliveryProperties.isEnabled(DeliveryType.CLIENT_FEATURE_FLAGS)).thenReturn(true);
        when(clientConfigurationService.get()).thenReturn(OpenFrameClientConfiguration.builder().featureFlags(FLAGS).build());
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        ForceClientFeatureFlagsResponse response = service.process(request);

        // verifications
        verify(deliveryRouter, times(2)).dispatch(seedCaptor.capture());
        List<ClientFeatureFlagsDeliverySeed> seeds = seedCaptor.getAllValues();
        assertThat(seeds).extracting(ClientFeatureFlagsDeliverySeed::getMachineId).containsExactly(MACHINE_ID, OTHER_MACHINE_ID);
        assertThat(seeds).extracting(ClientFeatureFlagsDeliverySeed::getAudience).containsOnly(DeliveryAudience.MACHINE);
        assertThat(seeds).extracting(ClientFeatureFlagsDeliverySeed::getFlags).containsOnly(FLAGS);
        assertThat(response.getItems()).extracting(ForceClientFeatureFlagsResponseItem::getStatus).containsOnly(ForceAgentStatus.PROCESSED);
    }

    @Test
    void process_configurationWithoutFlagsYet_emptySetSent() {
        // setup
        sendsThroughTheRouter();
        when(deliveryProperties.isEnabled(DeliveryType.CLIENT_FEATURE_FLAGS)).thenReturn(true);
        when(clientConfigurationService.get()).thenReturn(OpenFrameClientConfiguration.builder().build());

        // execution
        service.process(request);

        // verifications
        verify(deliveryRouter, times(2)).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getValue().getFlags()).isEmpty();
    }

    @Test
    void process_oneMachineFailsOneUnreachable_eachReportedOnItsOwn() {
        // setup
        sendsThroughTheRouter();
        when(deliveryProperties.isEnabled(DeliveryType.CLIENT_FEATURE_FLAGS)).thenReturn(true);
        when(clientConfigurationService.get()).thenReturn(OpenFrameClientConfiguration.builder().featureFlags(FLAGS).build());
        doThrow(new IllegalStateException("kafka down")).doReturn(false).when(deliveryRouter).dispatch(any());

        // execution
        ForceClientFeatureFlagsResponse response = service.process(request);

        // verifications
        assertThat(response.getItems()).extracting(ForceClientFeatureFlagsResponseItem::getStatus)
                .containsExactly(ForceAgentStatus.FAILED, ForceAgentStatus.FAILED);
    }

    @Test
    void process_typeOff_refused() {
        // setup
        when(deliveryProperties.isEnabled(DeliveryType.CLIENT_FEATURE_FLAGS)).thenReturn(false);

        // execution + verifications
        assertThatThrownBy(() -> service.process(request)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(clientConfigurationService, deliveryRouter);
    }

    @Test
    void process_noMachines_rejected() {
        // setup
        request.setMachineIds(List.of());

        // execution + verifications
        assertThatThrownBy(() -> service.process(request)).isInstanceOf(BadRequestException.class);
    }

    private void sendsThroughTheRouter() {
        when(natsAudit.setFeatureFlags(any(), any(), any()))
                .thenAnswer(call -> call.<BooleanSupplier>getArgument(2).getAsBoolean());
    }
}
