package com.openframe.api.service;

import com.openframe.api.dto.force.response.ForceAgentStatus;
import com.openframe.api.dto.force.response.ForceClientUpdateResponse;
import com.openframe.api.dto.force.response.ForceClientUpdateResponseItem;
import com.openframe.api.dto.update.ForceClientUpdateRequest;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.document.device.Machine;
import com.openframe.data.nats.delivery.ClientUpdateDeliverySeed;
import com.openframe.data.nats.delivery.route.DeviceCommandSender;
import com.openframe.data.repository.clientconfiguration.OpenFrameClientConfigurationRepository;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

import static org.springframework.util.CollectionUtils.isEmpty;

@Service
@RequiredArgsConstructor
@Slf4j
public class ForceClientUpdateService {

    private final MachineScopeGuard machineScopeGuard;
    private final OpenFrameClientConfigurationRepository clientConfigurationRepository;
    private final MachineRepository machineRepository;
    private final DeviceCommandSender deviceCommandSender;

    public ForceClientUpdateResponse process(ForceClientUpdateRequest request) {
        List<String> machineIds = request.getMachineId();
        validateMachineIds(machineIds);
        machineScopeGuard.requireVisible(machineIds);

        log.info("Process force client update request for machines {}", machineIds);

        List<ForceClientUpdateResponseItem> responseItems = machineIds.stream()
                .map(this::processMachine)
                .toList();

        ForceClientUpdateResponse response = new ForceClientUpdateResponse();
        response.setItems(responseItems);
        return response;
    }

    // one hand-off for every machine, the response still lists them
    public ForceClientUpdateResponse processAll() {
        log.info("Process force client update request for all machines");

        List<Machine> allMachines = machineRepository.findAll();
        List<String> machineIds = allMachines.stream()
                .map(Machine::getMachineId)
                .toList();
        log.info("Found {} machines to process", machineIds.size());

        List<ForceClientUpdateResponseItem> responseItems = CallerCustomers.restriction().isPresent()
                ? machineIds.stream().map(this::processMachine).toList()
                : everyMachine(machineIds);

        ForceClientUpdateResponse response = new ForceClientUpdateResponse();
        response.setItems(responseItems);
        return response;
    }

    /**
     * One hand-off that reaches every device of the tenant. Only for a caller with every customer: a caller limited
     * to some customers gets one hand-off per device they can see instead, the broadcast would reach the others.
     */
    private List<ForceClientUpdateResponseItem> everyMachine(List<String> machineIds) {
        ForceAgentStatus outcome = sendToEveryMachine();
        return machineIds.stream()
                .map(machineId -> buildResponseItem(machineId, outcome))
                .toList();
    }

    private ForceAgentStatus sendToEveryMachine() {
        try {
            OpenFrameClientConfiguration configuration = loadConfiguration();
            boolean carried = deviceCommandSender.updateClient(null, configuration,
                    () -> ClientUpdateDeliverySeed.forEveryMachine(configuration));
            return outcomeOf(carried);
        } catch (Exception e) {
            log.error("Failed to send the client update to every machine", e);
            return ForceAgentStatus.FAILED;
        }
    }

    private void validateMachineIds(List<String> machineIds) {
        if (isEmpty(machineIds)) {
            throw new BadRequestException("No machine ids provided");
        }
    }

    private ForceClientUpdateResponseItem processMachine(String machineId) {
        try {
            OpenFrameClientConfiguration configuration = loadConfiguration();
            boolean carried = deviceCommandSender.updateClient(machineId, configuration,
                    () -> ClientUpdateDeliverySeed.forMachine(machineId, configuration));
            ForceAgentStatus outcome = outcomeOf(carried);
            return buildResponseItem(machineId, outcome);
        } catch (Exception e) {
            log.error("Failed to process force client update message for machine {}", machineId, e);
            return buildResponseItem(machineId, ForceAgentStatus.FAILED);
        }
    }

    private OpenFrameClientConfiguration loadConfiguration() {
        return clientConfigurationRepository.findFirstByOrderByCreatedAtDesc()
                .orElseThrow(() -> new IllegalStateException("Not found client configuration"));
    }

    private static ForceAgentStatus outcomeOf(boolean carried) {
        return carried ? ForceAgentStatus.PROCESSED : ForceAgentStatus.FAILED;
    }

    private ForceClientUpdateResponseItem buildResponseItem(String machineId, ForceAgentStatus status) {
        ForceClientUpdateResponseItem responseItem = new ForceClientUpdateResponseItem();
        responseItem.setMachineId(machineId);
        responseItem.setStatus(status);
        return responseItem;
    }
}
