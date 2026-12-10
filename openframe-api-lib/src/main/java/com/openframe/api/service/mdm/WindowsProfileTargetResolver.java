package com.openframe.api.service.mdm;

import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineOrganizationView;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.organization.OrganizationRepository.OrganizationId;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.math.NumberUtils.toLong;

/** Finds the Windows PCs that belong to the customers selected for a profile. */
@Component
@RequiredArgsConstructor
public class WindowsProfileTargetResolver {

    private final OrganizationRepository organizations;
    private final MachineRepository machines;
    private final ToolConnectionRepository connections;

    public void requireCustomers(String tenantId, List<String> organizationIds) {
        if (!existingCustomerIds(tenantId, organizationIds).containsAll(organizationIds)) {
            throw new NotFoundException("A selected customer was not found");
        }
    }

    public List<Long> hostIds(String tenantId, List<String> organizationIds) {
        return sortedHostIds(targets(tenantId, organizationIds));
    }

    public List<Long> requireCustomersAndFindHostIds(String tenantId, List<String> organizationIds) {
        requireCustomers(tenantId, organizationIds);
        return sortedHostIds(connectedFleetTargets(tenantId, windowsMachines(tenantId, organizationIds)));
    }

    public Map<String, Long> targets(String tenantId, List<String> organizationIds) {
        List<String> customers = existingCustomerIds(tenantId, organizationIds);
        return connectedFleetTargets(tenantId, windowsMachines(tenantId, customers));
    }

    public Map<String, List<Long>> hostIdsByCustomer(String tenantId, List<String> organizationIds) {
        List<String> customers = existingCustomerIds(tenantId, organizationIds);
        List<MachineOrganizationView> devices = windowsMachines(tenantId, customers);
        Map<String, Long> targets = connectedFleetTargets(tenantId, devices);
        return devices.stream()
                .filter(device -> targets.containsKey(device.getMachineId()))
                .collect(Collectors.groupingBy(MachineOrganizationView::getOrganizationId,
                        Collectors.mapping(device -> targets.get(device.getMachineId()),
                                Collectors.collectingAndThen(Collectors.toSet(), List::copyOf))));
    }

    private List<MachineOrganizationView> windowsMachines(String tenantId, List<String> organizationIds) {
        if (organizationIds.isEmpty()) {
            return List.of();
        }
        return machines.findByTenantIdAndOrganizationIdInAndOsTypeAndStatusIn(
                tenantId, organizationIds, OsType.WINDOWS, DeviceStatus.CONNECTED);
    }

    private Map<String, Long> connectedFleetTargets(String tenantId, List<MachineOrganizationView> devices) {
        List<String> ids = devices.stream().map(MachineOrganizationView::getMachineId).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return connections.findOnPrimaryByTenantIdAndMachineIdInAndToolTypeAndStatus(
                        tenantId, ids, ToolType.FLEET_MDM, ConnectionStatus.CONNECTED)
                .stream().filter(connection -> fleetId(connection) > 0)
                .collect(Collectors.groupingBy(ToolConnection::getMachineId))
                .entrySet().stream()
                .filter(entry -> entry.getValue().size() == 1)
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> fleetId(entry.getValue().getFirst())));
    }

    public long requireHostId(String tenantId, String machineId, List<String> organizations) {
        Long id = targets(tenantId, organizations).get(machineId);
        if (id == null) {
            throw new NotFoundException("The PC is not assigned to this profile");
        }
        return id;
    }

    private List<String> existingCustomerIds(String tenantId, List<String> organizationIds) {
        return organizations.findOrganizationIdsOnPrimaryByTenantIdAndOrganizationIdIn(tenantId, organizationIds)
                .stream().map(OrganizationId::organizationId).toList();
    }

    private static List<Long> sortedHostIds(Map<String, Long> targets) {
        return targets.values().stream().distinct().sorted().toList();
    }

    private static long fleetId(ToolConnection connection) {
        return toLong(connection.getAgentToolId(), 0);
    }
}
