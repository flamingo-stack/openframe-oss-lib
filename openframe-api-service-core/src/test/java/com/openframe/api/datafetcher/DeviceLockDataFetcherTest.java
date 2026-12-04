package com.openframe.api.datafetcher;

import com.openframe.api.dto.device.LockWindowsDeviceInput;
import com.openframe.api.service.device.DeviceLockService;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.device.Machine;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceLockDataFetcherTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String MESSAGE = "Call +1 555 0142";
    private static final String USER_ID = "user-1";

    @Mock private DeviceLockService deviceLockService;

    @InjectMocks
    private DeviceLockDataFetcher dataFetcher;

    @Test
    void lockWindowsDevice_passesMachineMessageAndUserAndReturnsTheDevice() {
        // setup
        Machine machine = new Machine();
        AuthPrincipal technician = AuthPrincipal.builder().id(USER_ID).actorType(ActorType.ADMIN).build();
        when(deviceLockService.lockWindowsDevice(MACHINE_ID, MESSAGE, USER_ID)).thenReturn(machine);

        // execution
        Machine result = dataFetcher.lockWindowsDevice(new LockWindowsDeviceInput(MACHINE_ID, MESSAGE), technician);

        // verifications
        assertThat(result).isSameAs(machine);
    }

    @Test
    void lockWindowsDevice_agent_rejected() {
        // setup
        AuthPrincipal agent = AuthPrincipal.builder().id("machine-2").actorType(ActorType.AGENT).build();
        LockWindowsDeviceInput input = new LockWindowsDeviceInput(MACHINE_ID, MESSAGE);

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.lockWindowsDevice(input, agent)).isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(deviceLockService);
    }

    @Test
    void lockWindowsDevice_noPrincipal_rejected() {
        // setup
        LockWindowsDeviceInput input = new LockWindowsDeviceInput(MACHINE_ID, null);

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.lockWindowsDevice(input, null)).isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(deviceLockService);
    }
}
