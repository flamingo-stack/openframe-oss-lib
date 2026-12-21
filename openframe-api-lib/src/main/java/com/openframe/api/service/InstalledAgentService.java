package com.openframe.api.service;

import com.openframe.data.document.installedagents.InstalledAgent;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.repository.installedagents.InstalledAgentRepository;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.security.access.CallerCustomers;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The agents installed on a device. They carry no customer of their own: the lists are keyed by devices already read
 * through the customer filter, and for a person limited to some customers a lookup by the agent's own id (the Relay
 * node), by a device id or across the tenant leaves out the devices they cannot see.
 */
@Service
@Slf4j
@AllArgsConstructor
public class InstalledAgentService {

    private final InstalledAgentRepository installedAgentRepository;
    private final MachineRepository machineRepository;

    public List<List<InstalledAgent>> getInstalledAgentsForMachines(List<String> machineIds) {
        log.debug("Getting installed agents for {} machines", machineIds.size());

        if (machineIds.isEmpty()) {
            return new ArrayList<>();
        }

        List<InstalledAgent> allAgents = excludeDisconnected(installedAgentRepository.findByMachineIdIn(machineIds));
        Map<String, List<InstalledAgent>> agentsByMachineId = allAgents.stream()
                .collect(Collectors.groupingBy(InstalledAgent::getMachineId));

        return machineIds.stream()
                .map(machineId -> agentsByMachineId.getOrDefault(machineId, new ArrayList<>()))
                .collect(Collectors.toList());
    }

    public List<InstalledAgent> getInstalledAgentsForMachine(String machineId) {
        log.debug("Getting installed agents for machine: {}", machineId);
        if (!onVisibleMachine(machineId)) {
            return List.of();
        }
        return excludeDisconnected(installedAgentRepository.findByMachineId(machineId));
    }

    public List<InstalledAgent> getAllInstalledAgents() {
        log.debug("Getting all installed agents");
        List<InstalledAgent> agents = excludeDisconnected(installedAgentRepository.findAll());
        if (CallerCustomers.restriction().isEmpty()) {
            return agents;
        }
        Set<String> visible = machineRepository.findByMachineIdIn(
                        agents.stream().map(InstalledAgent::getMachineId).filter(Objects::nonNull).collect(Collectors.toSet()))
                .stream().map(Machine::getMachineId).collect(Collectors.toSet());
        return agents.stream().filter(agent -> visible.contains(agent.getMachineId())).toList();
    }

    public Optional<InstalledAgent> getInstalledAgent(String id) {
        log.debug("Getting installed agent by id: {}", id);
        return installedAgentRepository.findById(id)
                .filter(this::isNotDisconnected)
                .filter(agent -> onVisibleMachine(agent.getMachineId()));
    }

    public Optional<InstalledAgent> getInstalledAgentByMachineIdAndType(String machineId, String agentType) {
        log.debug("Getting installed agent for machine: {} and type: {}", machineId, agentType);
        if (!onVisibleMachine(machineId)) {
            return Optional.empty();
        }
        return installedAgentRepository.findByMachineIdAndAgentType(machineId, agentType)
                .filter(this::isNotDisconnected);
    }

    /** For a person limited to some customers, whether they can see the device; anyone else sees every device. */
    private boolean onVisibleMachine(String machineId) {
        return CallerCustomers.restriction().isEmpty() || machineRepository.existsByMachineId(machineId);
    }

    /** Marks every installed agent of a device DISCONNECTED: the device was deleted without its client's uninstall. */
    public void disconnectAll(String machineId) {
        List<InstalledAgent> agents = excludeDisconnected(installedAgentRepository.findByMachineId(machineId));
        String updatedAt = Instant.now().toString();
        agents.forEach(agent -> markDisconnected(agent, updatedAt));
        installedAgentRepository.saveAll(agents);
        log.info("Marked {} installed agents DISCONNECTED for machine {}", agents.size(), machineId);
    }

    private void markDisconnected(InstalledAgent agent, String updatedAt) {
        agent.setStatus(ConnectionStatus.DISCONNECTED);
        agent.setUpdatedAt(updatedAt);
    }

    private List<InstalledAgent> excludeDisconnected(List<InstalledAgent> agents) {
        return agents.stream()
                .filter(this::isNotDisconnected)
                .collect(Collectors.toList());
    }

    private boolean isNotDisconnected(InstalledAgent agent) {
        return agent.getStatus() != ConnectionStatus.DISCONNECTED;
    }
}

