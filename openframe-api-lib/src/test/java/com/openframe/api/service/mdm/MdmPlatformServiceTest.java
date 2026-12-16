package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.MdmPlatform;
import com.openframe.api.dto.mdm.MdmPlatformStatus;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MdmPlatformServiceTest {

    @Mock private FleetMdmClientProvider fleetProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private MachineRepository machineRepository;

    @InjectMocks
    private MdmPlatformService service;

    @Test
    void platforms_windowsMdmOn_returnsWindowsConnectedWithTheManagedPcs() {
        // setup
        givenWindowsMdm(true);
        givenManagedWindowsPcs(7L);

        // execution
        List<MdmPlatformStatus> platforms = service.platforms();

        // verifications
        assertThat(platforms).containsExactly(MdmPlatformStatus.builder()
                .platform(MdmPlatform.WINDOWS)
                .connected(true)
                .enrolledDevices(7)
                .build());
    }

    @Test
    void platforms_windowsMdmOff_returnsWindowsNotConnectedWithTheManagedPcs() {
        // setup
        givenWindowsMdm(false);
        givenManagedWindowsPcs(2L);

        // execution
        List<MdmPlatformStatus> platforms = service.platforms();

        // verifications
        assertThat(platforms).singleElement().satisfies(windows -> {
            assertThat(windows.getPlatform()).isEqualTo(MdmPlatform.WINDOWS);
            assertThat(windows.isConnected()).isFalse();
            assertThat(windows.getEnrolledDevices()).isEqualTo(2);
        });
    }

    @Test
    void platforms_fleetUnavailable_throwsWithoutCounting() {
        // setup
        when(fleetProvider.client()).thenReturn(fleet);
        when(fleet.isWindowsMdmEnabled()).thenThrow(new FleetMdmException("Failed to read whether Windows MDM is on in Fleet"));

        // execution / verifications
        assertThatThrownBy(() -> service.platforms()).isInstanceOf(FleetMdmException.class);
        verifyNoInteractions(machineRepository);
    }

    @Test
    void platforms_moreManagedPcsThanAnInt_throws() {
        // setup
        givenWindowsMdm(true);
        givenManagedWindowsPcs((long) Integer.MAX_VALUE + 1);

        // execution / verifications
        assertThatThrownBy(() -> service.platforms()).isInstanceOf(ArithmeticException.class);
    }

    private void givenWindowsMdm(boolean enabled) {
        when(fleetProvider.client()).thenReturn(fleet);
        when(fleet.isWindowsMdmEnabled()).thenReturn(enabled);
    }

    private void givenManagedWindowsPcs(long count) {
        when(machineRepository.countByStatusInAndOsTypeAndMdmEnrollmentState(DeviceStatus.CONNECTED, OsType.WINDOWS,
                DeviceMdmEnrollmentState.MANAGED)).thenReturn(count);
    }
}
