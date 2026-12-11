package com.openframe.api.datafetcher;

import com.openframe.api.datafetcher.mdm.DeviceWipeDataFetcher;
import com.openframe.api.dto.device.mdm.WipeWindowsDeviceInput;
import com.openframe.api.service.device.DeviceWipeService;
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
class DeviceWipeDataFetcherTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String CONFIRMATION = "DESKTOP-7Q2K9";
    private static final String USER_ID = "user-1";

    @Mock private DeviceWipeService deviceWipeService;

    @InjectMocks
    private DeviceWipeDataFetcher dataFetcher;

    @Test
    void wipeWindowsDevice_passesMachineConfirmationAndUserAndReturnsTheDevice() {
        // setup
        Machine machine = new Machine();
        AuthPrincipal technician = AuthPrincipal.builder().id(USER_ID).actorType(ActorType.ADMIN).build();
        when(deviceWipeService.wipeWindowsDevice(MACHINE_ID, CONFIRMATION, USER_ID)).thenReturn(machine);

        // execution
        Machine result = dataFetcher.wipeWindowsDevice(new WipeWindowsDeviceInput(MACHINE_ID, CONFIRMATION), technician);

        // verifications
        assertThat(result).isSameAs(machine);
    }

    @Test
    void wipeWindowsDevice_agent_rejected() {
        // setup
        AuthPrincipal agent = AuthPrincipal.builder().id("machine-2").actorType(ActorType.AGENT).build();
        WipeWindowsDeviceInput input = new WipeWindowsDeviceInput(MACHINE_ID, CONFIRMATION);

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.wipeWindowsDevice(input, agent)).isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(deviceWipeService);
    }

    @Test
    void wipeWindowsDevice_noPrincipal_rejected() {
        // setup
        WipeWindowsDeviceInput input = new WipeWindowsDeviceInput(MACHINE_ID, CONFIRMATION);

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.wipeWindowsDevice(input, null)).isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(deviceWipeService);
    }
}
