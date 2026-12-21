package com.openframe.api.service;

import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.security.access.CallerCustomers;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * A device's tool connections. They carry no customer of their own: the lists are keyed by devices already read
 * through the customer filter, and a lookup by the connection's own id (the Relay node) or by a device id finds
 * nothing for a person limited to some customers when the device is not one they can see.
 */
@Service
@Slf4j
@Transactional(readOnly = true)
@AllArgsConstructor
public class ToolConnectionService {

    private final ToolConnectionRepository toolConnectionRepository;
    private final MachineRepository machineRepository;

    public Optional<ToolConnection> findById(String id) {
        return toolConnectionRepository.findById(id)
                .filter(this::isNotDisconnected)
                .filter(connection -> onVisibleMachine(connection.getMachineId()));
    }

    /** For a person limited to some customers, whether they can see the device; anyone else sees every device. */
    private boolean onVisibleMachine(String machineId) {
        return CallerCustomers.restriction().isEmpty() || machineRepository.existsByMachineId(machineId);
    }

    /**
     * Method to get tool connections for multiple machines (core logic for DataLoader)
     */
    public List<List<ToolConnection>> getToolConnectionsForMachines(List<String> machineIds) {
        log.debug("Getting tool connections for {} machines", machineIds.size());

        if (machineIds.isEmpty()) {
            return new ArrayList<>();
        }

        List<ToolConnection> allConnections = excludeDisconnected(toolConnectionRepository.findByMachineIdIn(machineIds));
        Map<String, List<ToolConnection>> connectionsByMachineId = allConnections.stream()
                .collect(Collectors.groupingBy(ToolConnection::getMachineId));

        return machineIds.stream()
                .map(machineId -> connectionsByMachineId.getOrDefault(machineId, new ArrayList<>()))
                .collect(Collectors.toList());
    }

    public List<ToolConnection> getToolConnectionsForMachine(String machineId) {
        log.debug("Getting tool connections for machine: {}", machineId);
        if (!onVisibleMachine(machineId)) {
            return List.of();
        }
        return excludeDisconnected(toolConnectionRepository.findByMachineId(machineId));
    }

    /** Marks every tool connection of a device DISCONNECTED: the device was deleted without its client's uninstall. */
    @Transactional
    public void disconnectAll(String machineId) {
        List<ToolConnection> connections = excludeDisconnected(toolConnectionRepository.findByMachineId(machineId));
        Instant disconnectedAt = Instant.now();
        connections.forEach(connection -> markDisconnected(connection, disconnectedAt));
        toolConnectionRepository.saveAll(connections);
        log.info("Marked {} tool connections DISCONNECTED for machine {}", connections.size(), machineId);
    }

    private void markDisconnected(ToolConnection connection, Instant disconnectedAt) {
        connection.setStatus(ConnectionStatus.DISCONNECTED);
        connection.setDisconnectedAt(disconnectedAt);
    }

    private List<ToolConnection> excludeDisconnected(List<ToolConnection> connections) {
        return connections.stream()
                .filter(this::isNotDisconnected)
                .collect(Collectors.toList());
    }

    private boolean isNotDisconnected(ToolConnection connection) {
        return connection.getStatus() != ConnectionStatus.DISCONNECTED;
    }
}