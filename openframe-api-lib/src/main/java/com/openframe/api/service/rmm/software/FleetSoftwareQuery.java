package com.openframe.api.service.rmm.software;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.fleet.FleetSoftware;
import com.openframe.data.document.rmm.software.FleetSource;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.fleet.FleetHostSoftwareRepository;
import com.openframe.data.repository.fleet.FleetSoftwareRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class FleetSoftwareQuery {

    private final ToolConnectionRepository toolConnectionRepository;
    private final MachineRepository machineRepository;
    private final FleetSoftwareRepository fleetSoftwareRepository;
    private final FleetHostSoftwareRepository fleetHostSoftwareRepository;

    public Map<Long, List<String>> machineIdsByTitleId(String tenantId, Collection<Long> titleIds) {
        List<FleetSoftware> versions = fleetSoftwareRepository.findByTitleIdIn(titleIds);
        Map<Long, String> machineIdByHostId = activeMachineIdByHostId(tenantId);
        Map<String, Set<Long>> titleIdsByMachineId =
                valuesByMachineId(versions, machineIdByHostId, FleetSoftware::getTitleId);
        return titleIds.stream()
                .distinct()
                .collect(Collectors.toMap(Function.identity(), titleId -> machineIdsWith(titleId, titleIdsByMachineId)));
    }

    public Map<String, Set<String>> caskTokensByMachineId(String tenantId, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return Map.of();
        }
        String caskSource = FleetSource.HOMEBREW_CASKS.getFleetName();
        List<FleetSoftware> casks = fleetSoftwareRepository.findBySource(caskSource);
        List<ToolConnection> connections = toolConnectionRepository.findByTenantIdAndMachineIdInAndToolTypeAndStatus(
                tenantId, machineIds, ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        Map<Long, String> machineIdByHostId = machineIdByHostId(connections);
        return valuesByMachineId(casks, machineIdByHostId, FleetSoftwareQuery::caskTokenOf);
    }

    private <T> Map<String, Set<T>> valuesByMachineId(List<FleetSoftware> versions, Map<Long, String> machineIdByHostId,
                                                      Function<FleetSoftware, T> valueOf) {
        if (versions.isEmpty() || machineIdByHostId.isEmpty()) {
            return Map.of();
        }
        Map<Long, T> valueBySoftwareId = versions.stream().collect(Collectors.toMap(FleetSoftware::getId, valueOf));
        Set<Long> softwareIds = valueBySoftwareId.keySet();
        Set<Long> hostIds = machineIdByHostId.keySet();
        return fleetHostSoftwareRepository.findBySoftwareIdInAndHostIdIn(softwareIds, hostIds).stream()
                .collect(Collectors.groupingBy(installed -> machineIdByHostId.get(installed.getHostId()),
                        Collectors.mapping(installed -> valueBySoftwareId.get(installed.getSoftwareId()), Collectors.toSet())));
    }

    private Map<Long, String> activeMachineIdByHostId(String tenantId) {
        List<ToolConnection> connections = toolConnectionRepository.findByTenantIdAndToolTypeAndStatus(
                tenantId, ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        List<String> machineIds = connections.stream().map(ToolConnection::getMachineId).toList();
        Set<String> activeMachineIds =
                machineRepository.findMachineIdsByMachineIdInAndStatusNotIn(machineIds, DeviceStatus.FROZEN).stream()
                        .map(MachineIdView::getMachineId)
                        .collect(Collectors.toSet());
        List<ToolConnection> activeConnections = connections.stream()
                .filter(connection -> activeMachineIds.contains(connection.getMachineId()))
                .toList();
        return machineIdByHostId(activeConnections);
    }

    private static Map<Long, String> machineIdByHostId(List<ToolConnection> connections) {
        return connections.stream()
                .filter(FleetSoftwareQuery::hasHostId)
                .collect(Collectors.toMap(connection -> Long.valueOf(connection.getAgentToolId()),
                        ToolConnection::getMachineId, (first, second) -> first));
    }

    private static boolean hasHostId(ToolConnection connection) {
        String hostId = connection.getAgentToolId();
        return hostId != null && !hostId.isEmpty() && hostId.chars().allMatch(Character::isDigit);
    }

    private static String caskTokenOf(FleetSoftware cask) {
        return cask.getName().toLowerCase(Locale.ROOT);
    }

    private static List<String> machineIdsWith(Long titleId, Map<String, Set<Long>> titleIdsByMachineId) {
        return titleIdsByMachineId.entrySet().stream()
                .filter(titlesOfMachine -> titlesOfMachine.getValue().contains(titleId))
                .map(Map.Entry::getKey)
                .toList();
    }
}
