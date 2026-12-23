package com.openframe.api.service;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.nats.delivery.route.DeviceCommandSender;
import com.openframe.data.nats.delivery.route.NatsAudit;
import com.openframe.api.dto.force.response.ForceAgentStatus;
import com.openframe.api.dto.force.response.ForceToolAgentUpdateResponseItem;
import com.openframe.api.dto.update.ForceToolAgentUpdateRequest;
import com.openframe.api.dto.update.ForceToolAgentUpdateResponse;
import com.openframe.data.document.clientconfiguration.DownloadConfiguration;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.toolagent.IntegratedToolAgent;
import com.openframe.data.nats.delivery.ToolUpdateDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.toolagent.IntegratedToolAgentRepository;
import com.openframe.delivery.spec.DeliveryAudience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ForceToolAgentUpdateServiceTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String OTHER_MACHINE_ID = "mach-43";
    private static final String TOOL_AGENT_KEY = "fleetmdm-agent";

    @Mock private IntegratedToolAgentRepository toolAgentRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private NatsAudit natsAudit;
    @Mock private ApiServiceAudit apiServiceAudit;
    @Captor private ArgumentCaptor<ToolUpdateDeliverySeed> seedCaptor;
    private ForceToolAgentUpdateService service;

    private IntegratedToolAgent toolAgent;
    private ForceToolAgentUpdateRequest request;

    @AfterEach
    void clearCaller() {
        SecurityContextHolder.clearContext();
    }

    @BeforeEach
    void setUp() {
        service = new ForceToolAgentUpdateService(new MachineScopeGuard(mock(MachineRepository.class)), toolAgentRepository,
                machineRepository, new DeviceCommandSender(deliveryRouter, natsAudit), apiServiceAudit);
        toolAgent = new IntegratedToolAgent();
        toolAgent.setKey(TOOL_AGENT_KEY);
        toolAgent.setVersion("1.2.3");
        toolAgent.setDownloadConfigurations(List.of(
                DownloadConfiguration.builder().os("windows").build(),
                DownloadConfiguration.builder().os("macos").minOsVersion("13.0").build()));
        request = new ForceToolAgentUpdateRequest();
        request.setToolAgentId(TOOL_AGENT_KEY);
        request.setMachineIds(List.of(MACHINE_ID, OTHER_MACHINE_ID));
    }

    @Test
    void process_routeCarriesIt_oneDeliveryPerMachine() {
        // setup
        sendsThroughTheRouter();
        when(toolAgentRepository.findByKey(TOOL_AGENT_KEY)).thenReturn(Optional.of(toolAgent));
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        ForceToolAgentUpdateResponse response = service.process(request);

        // verifications
        verify(deliveryRouter, times(2)).dispatch(seedCaptor.capture());
        List<ToolUpdateDeliverySeed> seeds = seedCaptor.getAllValues();
        assertThat(seeds).extracting(ToolUpdateDeliverySeed::getMachineId).containsExactly(MACHINE_ID, OTHER_MACHINE_ID);
        assertThat(seeds).extracting(ToolUpdateDeliverySeed::getAudience).containsOnly(DeliveryAudience.MACHINE);
        assertThat(seeds).extracting(ToolUpdateDeliverySeed::getTargetId).containsOnly(TOOL_AGENT_KEY);
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getStatus).containsOnly(ForceAgentStatus.PROCESSED);
    }

    @Test
    void process_noRouteReachesOneMachine_thatOneFailed() {
        // setup
        sendsThroughTheRouter();
        when(toolAgentRepository.findByKey(TOOL_AGENT_KEY)).thenReturn(Optional.of(toolAgent));
        when(deliveryRouter.dispatch(any())).thenReturn(true, false);

        // execution
        ForceToolAgentUpdateResponse response = service.process(request);

        // verifications
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getStatus)
                .containsExactly(ForceAgentStatus.PROCESSED, ForceAgentStatus.FAILED);
    }

    @Test
    void processAll_oneHandOffForEveryMachineListedPerMachine() {
        // setup
        sendsThroughTheRouter();
        when(toolAgentRepository.findByKey(TOOL_AGENT_KEY)).thenReturn(Optional.of(toolAgent));
        when(machineRepository.findAll()).thenReturn(List.of(machine(MACHINE_ID), machine(OTHER_MACHINE_ID)));
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        ForceToolAgentUpdateResponse response = service.processAll(TOOL_AGENT_KEY);

        // verifications
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getValue().getAudience()).isEqualTo(DeliveryAudience.EVERY_MACHINE);
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getMachineId).containsExactly(MACHINE_ID, OTHER_MACHINE_ID);
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getStatus).containsOnly(ForceAgentStatus.PROCESSED);
    }

    @Test
    void processAll_callerLimitedToSomeCustomers_oneDeliveryPerVisibleMachineAndNoBroadcast() {
        // setup: the template hands back only the caller's devices
        ScopedTestCallers.signInScopedTo("org-a");
        sendsThroughTheRouter();
        when(toolAgentRepository.findByKey(TOOL_AGENT_KEY)).thenReturn(Optional.of(toolAgent));
        when(machineRepository.findAll()).thenReturn(List.of(machine(MACHINE_ID)));
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        ForceToolAgentUpdateResponse response = service.processAll(TOOL_AGENT_KEY);

        // verifications: a broadcast would reach the other customers' devices
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getValue().getAudience()).isEqualTo(DeliveryAudience.MACHINE);
        assertThat(seedCaptor.getValue().getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getMachineId).containsExactly(MACHINE_ID);
    }

    @Test
    void processAll_handOffFails_everyMachineListedFailed() {
        // setup
        sendsThroughTheRouter();
        when(toolAgentRepository.findByKey(TOOL_AGENT_KEY)).thenReturn(Optional.of(toolAgent));
        when(machineRepository.findAll()).thenReturn(List.of(machine(MACHINE_ID)));
        doThrow(new IllegalStateException("kafka down")).when(deliveryRouter).dispatch(any());

        // execution
        ForceToolAgentUpdateResponse response = service.processAll(TOOL_AGENT_KEY);

        // verifications
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getStatus).containsExactly(ForceAgentStatus.FAILED);
    }

    @Test
    void process_noToolAgentId_rejected() {
        // setup
        request.setToolAgentId(" ");

        // execution + verifications
        assertThatThrownBy(() -> service.process(request)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void process_macBelowMinimum_notSupportedAndOnlyOtherMachineDispatched() {
        // setup
        sendsThroughTheRouter();
        when(toolAgentRepository.findByKey(TOOL_AGENT_KEY)).thenReturn(Optional.of(toolAgent));
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(mac(MACHINE_ID, "11.7.10")));
        when(machineRepository.findByMachineId(OTHER_MACHINE_ID)).thenReturn(Optional.of(mac(OTHER_MACHINE_ID, "14.2")));
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        ForceToolAgentUpdateResponse response = service.process(request);

        // verifications
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getValue().getMachineId()).isEqualTo(OTHER_MACHINE_ID);
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getStatus)
                .containsExactly(ForceAgentStatus.NOT_SUPPORTED, ForceAgentStatus.PROCESSED);
        verify(apiServiceAudit).recordToolAgentUpdateNotSupported(MACHINE_ID, toolAgent);
        verifyNoMoreInteractions(apiServiceAudit);
    }

    @Test
    void process_everyMacBelowMinimum_nothingDispatched() {
        // setup
        when(toolAgentRepository.findByKey(TOOL_AGENT_KEY)).thenReturn(Optional.of(toolAgent));
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(mac(MACHINE_ID, "12.7")));
        when(machineRepository.findByMachineId(OTHER_MACHINE_ID)).thenReturn(Optional.of(mac(OTHER_MACHINE_ID, "11.7.10")));

        // execution
        ForceToolAgentUpdateResponse response = service.process(request);

        // verifications
        verify(deliveryRouter, never()).dispatch(any());
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getStatus)
                .containsOnly(ForceAgentStatus.NOT_SUPPORTED);
    }

    @Test
    void process_macWithUnknownVersion_dispatched() {
        // setup
        sendsThroughTheRouter();
        when(toolAgentRepository.findByKey(TOOL_AGENT_KEY)).thenReturn(Optional.of(toolAgent));
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(mac(MACHINE_ID, null)));
        when(machineRepository.findByMachineId(OTHER_MACHINE_ID)).thenReturn(Optional.empty());
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        ForceToolAgentUpdateResponse response = service.process(request);

        // verifications
        verify(deliveryRouter, times(2)).dispatch(any());
        assertThat(response.getItems()).extracting(ForceToolAgentUpdateResponseItem::getStatus)
                .containsOnly(ForceAgentStatus.PROCESSED);
    }

    private static Machine machine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return machine;
    }

    private static Machine mac(String machineId, String osVersion) {
        Machine machine = machine(machineId);
        machine.setOsType(OsType.MAC_OS);
        machine.setOsVersion(osVersion);
        return machine;
    }

    private void sendsThroughTheRouter() {
        when(natsAudit.updateToolAgent(any(), any(), any()))
                .thenAnswer(call -> call.<BooleanSupplier>getArgument(2).getAsBoolean());
    }
}
