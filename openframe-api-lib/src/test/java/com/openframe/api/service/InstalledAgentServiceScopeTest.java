package com.openframe.api.service;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.installedagents.InstalledAgent;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.installedagents.InstalledAgentRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static com.openframe.api.service.ScopedTestCallers.signInScopedTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Installed agents carry no customer: a limited person reaches them only through a device they can see. */
@ExtendWith(MockitoExtension.class)
class InstalledAgentServiceScopeTest {

    @Mock private InstalledAgentRepository installedAgentRepository;
    @Mock private MachineRepository machineRepository;
    @InjectMocks private InstalledAgentService service;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getInstalledAgent_personLimitedToA_agentOnADeviceOfB_isNotFound() {
        signInScopedTo("org-a");
        when(installedAgentRepository.findById("agent-b")).thenReturn(Optional.of(agent("agent-b", "m-b")));
        when(machineRepository.existsByMachineId("m-b")).thenReturn(false);

        assertThat(service.getInstalledAgent("agent-b")).isEmpty();
    }

    @Test
    void getInstalledAgent_personLimitedToA_agentOnTheirDevice_isFound() {
        signInScopedTo("org-a");
        when(installedAgentRepository.findById("agent-a")).thenReturn(Optional.of(agent("agent-a", "m-a")));
        when(machineRepository.existsByMachineId("m-a")).thenReturn(true);

        assertThat(service.getInstalledAgent("agent-a")).isPresent();
    }

    @Test
    void getAllAndByDevice_personLimitedToA_leaveOutTheDevicesOfB() {
        signInScopedTo("org-a");
        when(installedAgentRepository.findAll()).thenReturn(List.of(agent("agent-a", "m-a"), agent("agent-b", "m-b")));
        when(machineRepository.findByMachineIdIn(any())).thenReturn(List.of(machine("m-a")));
        when(machineRepository.existsByMachineId("m-b")).thenReturn(false);

        assertThat(service.getAllInstalledAgents()).extracting(InstalledAgent::getId).containsExactly("agent-a");
        assertThat(service.getInstalledAgentsForMachine("m-b")).isEmpty();
        assertThat(service.getInstalledAgentByMachineIdAndType("m-b", "openframe-client")).isEmpty();
        verify(installedAgentRepository, never()).findByMachineId(anyString());
    }

    @Test
    void getInstalledAgent_callerNotLimited_deviceIsNotLookedUp() {
        when(installedAgentRepository.findById("agent-b")).thenReturn(Optional.of(agent("agent-b", "m-b")));

        assertThat(service.getInstalledAgent("agent-b")).isPresent();
        verify(machineRepository, never()).existsByMachineId(anyString());
    }

    private static InstalledAgent agent(String id, String machineId) {
        InstalledAgent agent = new InstalledAgent();
        agent.setId(id);
        agent.setMachineId(machineId);
        return agent;
    }

    private static Machine machine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return machine;
    }
}
