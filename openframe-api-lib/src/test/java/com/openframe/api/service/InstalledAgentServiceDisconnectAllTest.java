package com.openframe.api.service;

import com.openframe.data.document.installedagents.InstalledAgent;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.repository.installedagents.InstalledAgentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstalledAgentServiceDisconnectAllTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String EARLIER = "2026-01-01T00:00:00Z";

    @Mock private InstalledAgentRepository installedAgentRepository;
    @InjectMocks private InstalledAgentService service;

    @Test
    void disconnectAll_connectedAgent_markedDisconnectedWithTime() {
        // setup
        InstalledAgent connected = agent(ConnectionStatus.CONNECTED);
        when(installedAgentRepository.findByMachineId(MACHINE_ID)).thenReturn(List.of(connected));

        // execution
        service.disconnectAll(MACHINE_ID);

        // verifications
        assertThat(connected.getStatus()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(connected.getUpdatedAt()).isNotEqualTo(EARLIER);
        verify(installedAgentRepository).saveAll(List.of(connected));
    }

    @Test
    void disconnectAll_alreadyDisconnectedAgent_leftAsItWas() {
        // setup
        InstalledAgent disconnected = agent(ConnectionStatus.DISCONNECTED);
        when(installedAgentRepository.findByMachineId(MACHINE_ID)).thenReturn(List.of(disconnected));

        // execution
        service.disconnectAll(MACHINE_ID);

        // verifications
        assertThat(disconnected.getUpdatedAt()).isEqualTo(EARLIER);
        verify(installedAgentRepository).saveAll(List.of());
    }

    private static InstalledAgent agent(ConnectionStatus status) {
        InstalledAgent agent = new InstalledAgent();
        agent.setMachineId(MACHINE_ID);
        agent.setStatus(status);
        agent.setUpdatedAt(EARLIER);
        return agent;
    }
}
