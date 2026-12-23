package com.openframe.api.service;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static com.openframe.api.service.ScopedTestCallers.signInScopedTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Tool connections carry no customer: a limited person reaches them only through a device they can see. */
@ExtendWith(MockitoExtension.class)
class ToolConnectionServiceScopeTest {

    @Mock private ToolConnectionRepository toolConnectionRepository;
    @Mock private MachineRepository machineRepository;
    @InjectMocks private ToolConnectionService service;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void findById_personLimitedToA_connectionOfADeviceOfB_isNotFound() {
        signInScopedTo("org-a");
        when(toolConnectionRepository.findById("tc-b")).thenReturn(Optional.of(connection("tc-b", "m-b")));
        when(machineRepository.existsByMachineId("m-b")).thenReturn(false);

        assertThat(service.findById("tc-b")).isEmpty();
        assertThat(service.getToolConnectionsForMachine("m-b")).isEmpty();
        verify(toolConnectionRepository, never()).findByMachineId(anyString());
    }

    @Test
    void findById_personLimitedToA_connectionOfTheirDevice_isFound() {
        signInScopedTo("org-a");
        when(toolConnectionRepository.findById("tc-a")).thenReturn(Optional.of(connection("tc-a", "m-a")));
        when(machineRepository.existsByMachineId("m-a")).thenReturn(true);

        assertThat(service.findById("tc-a")).isPresent();
    }

    @Test
    void findById_callerNotLimited_deviceIsNotLookedUp() {
        when(toolConnectionRepository.findById("tc-b")).thenReturn(Optional.of(connection("tc-b", "m-b")));

        assertThat(service.findById("tc-b")).isPresent();
        verify(machineRepository, never()).existsByMachineId(anyString());
    }

    private static ToolConnection connection(String id, String machineId) {
        ToolConnection connection = new ToolConnection();
        connection.setId(id);
        connection.setMachineId(machineId);
        return connection;
    }
}
