package com.openframe.api.service;

import com.openframe.api.dto.force.request.ForceToolInstallationRequest;
import com.openframe.api.dto.force.response.ForceToolAgentInstallationResponse;
import com.openframe.api.dto.force.response.ForceToolAgentInstallationResponseItem;
import com.openframe.api.dto.force.response.ForceAgentStatus;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.toolagent.IntegratedToolAgent;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.IntegratedToolAgentService;
import com.openframe.data.service.ToolInstallationOutcome;
import com.openframe.data.service.ToolInstallationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

import static org.apache.commons.lang3.ObjectUtils.isEmpty;
import static org.apache.commons.lang3.StringUtils.isBlank;

@Service
@RequiredArgsConstructor
@Slf4j
public class ForceToolInstallationService {

    private final IntegratedToolAgentService integratedToolAgentService;
    private final ToolInstallationService toolInstallationService;
    private final MachineRepository machineRepository;
    private final ApiServiceAudit apiServiceAudit;

    public ForceToolAgentInstallationResponse process(ForceToolInstallationRequest request) {
        String toolAgentId = request.getToolAgentId();
        List<String> machineIds = request.getMachineIds();

        validateToolAgentId(toolAgentId);
        validateMachineIds(machineIds);

        log.info("Process force tool {} installation request for machines {}", toolAgentId, machineIds);

        List<ForceToolAgentInstallationResponseItem> responseItems = processMachines(machineIds, toolAgentId);

        ForceToolAgentInstallationResponse response = new ForceToolAgentInstallationResponse();
        response.setItems(responseItems);

        return response;
    }

    public ForceToolAgentInstallationResponse processAll(String toolAgentId) {
        return processAll(toolAgentId, false);
    }

    public ForceToolAgentInstallationResponse processAll(String toolAgentId, boolean reinstall) {
        validateToolAgentId(toolAgentId);

        log.info("Process force tool {} {} request for all machines", toolAgentId, reinstall ? "reinstallation" : "installation");

        List<Machine> allMachines = machineRepository.findAll();
        List<String> machineIds = allMachines.stream()
                .map(Machine::getMachineId)
                .toList();

        log.info("Found {} machines to process", machineIds.size());

        List<ForceToolAgentInstallationResponseItem> responseItems = processMachines(machineIds, toolAgentId, reinstall);

        ForceToolAgentInstallationResponse response = new ForceToolAgentInstallationResponse();
        response.setItems(responseItems);

        return response;
    }

    public ForceToolAgentInstallationResponse processReinstall(ForceToolInstallationRequest request) {
        String toolAgentId = request.getToolAgentId();
        List<String> machineIds = request.getMachineIds();

        validateToolAgentId(toolAgentId);
        validateMachineIds(machineIds);

        log.info("Process force tool {} reinstallation request for machines {}", toolAgentId, machineIds);

        List<ForceToolAgentInstallationResponseItem> responseItems = processMachines(machineIds, toolAgentId, true);

        ForceToolAgentInstallationResponse response = new ForceToolAgentInstallationResponse();
        response.setItems(responseItems);

        return response;
    }

    public ForceToolAgentInstallationResponse processReinstallAll(String toolAgentId) {
        return processAll(toolAgentId, true);
    }

    private List<ForceToolAgentInstallationResponseItem> processMachines(List<String> machineIds, String toolAgentId) {
        return processMachines(machineIds, toolAgentId, false);
    }

    private List<ForceToolAgentInstallationResponseItem> processMachines(List<String> machineIds, String toolAgentId, boolean reinstall) {
        return machineIds.stream()
                .map(machineId -> processMachine(machineId, toolAgentId, reinstall))
                .toList();
    }

    private void validateToolAgentId(String toolAgentId) {
        if (isBlank(toolAgentId)) {
            throw new BadRequestException("No tool agent id provided");
        }
    }

    private void validateMachineIds(List<String> machineIds) {
        if (isEmpty(machineIds)) {
            throw new BadRequestException("No machine ids provided");
        }
    }

    private ForceToolAgentInstallationResponseItem processMachine(String machineId, String toolAgentId) {
        return processMachine(machineId, toolAgentId, false);
    }

    private ForceToolAgentInstallationResponseItem processMachine(String machineId, String toolAgentId, boolean reinstall) {
        try {
            IntegratedToolAgent toolAgent = integratedToolAgentService.findByKey(toolAgentId)
                    .orElseThrow(() -> new IllegalStateException("Not found tool agent configuration for " + toolAgentId));
            ToolInstallationOutcome outcome = toolInstallationService.process(machineId, toolAgent, reinstall);
            if (outcome == ToolInstallationOutcome.NOT_SUPPORTED) {
                apiServiceAudit.recordToolAgentNotSupported(machineId, toolAgentId, reinstall);
            }
            ForceAgentStatus status = switch (outcome) {
                case DISPATCHED -> ForceAgentStatus.PROCESSED;
                case NOT_SUPPORTED -> ForceAgentStatus.NOT_SUPPORTED;
                case NOT_CARRIED, FAILED -> ForceAgentStatus.FAILED;
            };
            return buildResponseItem(machineId, toolAgentId, status);
        } catch (Exception e) {
            log.error("Failed to process force tool {} installation message for machine {}", toolAgentId, machineId, e);
            return buildResponseItem(machineId, toolAgentId, ForceAgentStatus.FAILED);
        }
    }


    private ForceToolAgentInstallationResponseItem buildResponseItem(String machineId, String toolAgentId, ForceAgentStatus status) {
        ForceToolAgentInstallationResponseItem responseItem = new ForceToolAgentInstallationResponseItem();
        responseItem.setMachineId(machineId);
        responseItem.setToolAgentId(toolAgentId);
        responseItem.setStatus(status);

        return responseItem;
    }
}
