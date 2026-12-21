package com.openframe.api.service;

import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ToolConnectionServiceDisconnectAllTest {

    private static final String MACHINE_ID = "mach-42";

    @Mock private ToolConnectionRepository toolConnectionRepository;
    @InjectMocks private ToolConnectionService service;

    @Test
    void disconnectAll_connectedConnection_markedDisconnectedWithTime() {
        // setup
        ToolConnection connected = connection(ConnectionStatus.CONNECTED, null);
        when(toolConnectionRepository.findByMachineId(MACHINE_ID)).thenReturn(List.of(connected));

        // execution
        service.disconnectAll(MACHINE_ID);

        // verifications
        assertThat(connected.getStatus()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(connected.getDisconnectedAt()).isNotNull();
        verify(toolConnectionRepository).saveAll(List.of(connected));
    }

    @Test
    void disconnectAll_alreadyDisconnectedConnection_leftAsItWas() {
        // setup
        Instant earlier = Instant.parse("2026-01-01T00:00:00Z");
        ToolConnection disconnected = connection(ConnectionStatus.DISCONNECTED, earlier);
        when(toolConnectionRepository.findByMachineId(MACHINE_ID)).thenReturn(List.of(disconnected));

        // execution
        service.disconnectAll(MACHINE_ID);

        // verifications
        assertThat(disconnected.getDisconnectedAt()).isEqualTo(earlier);
        verify(toolConnectionRepository).saveAll(List.of());
    }

    private static ToolConnection connection(ConnectionStatus status, Instant disconnectedAt) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId(MACHINE_ID);
        connection.setStatus(status);
        connection.setDisconnectedAt(disconnectedAt);
        return connection;
    }
}
