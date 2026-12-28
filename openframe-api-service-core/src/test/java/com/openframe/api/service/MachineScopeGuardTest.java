package com.openframe.api.service;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MachineScopeGuardTest {

    private final MachineRepository machineRepository = mock(MachineRepository.class);
    private final MachineScopeGuard guard = new MachineScopeGuard(machineRepository);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signInScopedTo(String... organizationIds) {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds)));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    private static Machine machine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return machine;
    }

    @Test
    @DisplayName("Given a caller with every customer, when devices are checked, then nothing is read and nothing refused")
    void unrestricted_notChecked() {
        assertThatCode(() -> guard.requireVisible(List.of("m-any"))).doesNotThrowAnyException();
        verifyNoInteractions(machineRepository);
    }

    @Test
    @DisplayName("Given a caller limited to A, when every device is visible, then the operation goes on")
    void restricted_visibleDevices() {
        signInScopedTo("org-a");
        when(machineRepository.findByMachineIdIn(any())).thenReturn(List.of(machine("m-a1"), machine("m-a2")));

        assertThatCode(() -> guard.requireVisible(List.of("m-a1", "m-a2"))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Given a caller limited to A, when one device is another customer's, then it answers not found")
    void restricted_outsideDevice() {
        signInScopedTo("org-a");
        when(machineRepository.findByMachineIdIn(any())).thenReturn(List.of(machine("m-a1")));

        assertThatThrownBy(() -> guard.requireVisible(List.of("m-a1", "m-b1")))
                .isInstanceOf(DeviceNotFoundException.class)
                .hasMessageContaining("m-b1");
    }
}
