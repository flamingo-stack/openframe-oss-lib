package com.openframe.api.service.rmm.osupdate;

import org.junit.jupiter.params.provider.NullAndEmptySource;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.api.dto.rmm.osupdate.DeviceOsStateResponse;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.mapper.DeviceOsResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.osupdate.release.WindowsRelease;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import com.openframe.core.exception.NotFoundException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceOsStateServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final Instant NEWEST = Instant.parse("2026-11-20T09:14:03.120Z");

    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private DeviceService deviceService;
    @Mock private OsVersionService osVersionService;
    @Mock private DeviceOsResponseMapper deviceOsResponseMapper;
    @Mock private TenantIdProvider tenantIdProvider;

    @InjectMocks private DeviceOsStateService deviceOsStateService;

    @Test
    void findOsState_deviceThatReported_itsStateOfTheCallersTenant() {
        // setup
        DeviceOsState state = DeviceOsState.builder().tenantId(TENANT_ID).machineId(MACHINE_ID).receivedAt(NEWEST).build();
        DeviceOsStateResponse response = DeviceOsStateResponse.builder().receivedAt(NEWEST).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.of(state));
        when(deviceOsResponseMapper.toResponse(state)).thenReturn(response);

        // execution
        DeviceOsStateResponse found = deviceOsStateService.findOsState(MACHINE_ID);

        // verifications
        assertThat(found).isSameAs(response);
        verifyNoInteractions(osVersionService);
    }

    @Test
    void findOsState_deviceThatNeverReported_null() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        DeviceOsStateResponse found = deviceOsStateService.findOsState(MACHINE_ID);

        // verifications
        assertThat(found).isNull();
        verifyNoInteractions(deviceOsResponseMapper);
    }

    @Test
    void findOsState_unknownDevice_throwsDeviceNotFound() {
        // setup
        doThrow(new DeviceNotFoundException("Device not found: " + MACHINE_ID))
                .when(deviceService).verifyExists(MACHINE_ID);

        // execution
        DeviceNotFoundException ex = assertThrows(DeviceNotFoundException.class,
                () -> deviceOsStateService.findOsState(MACHINE_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Device not found: " + MACHINE_ID);
        verifyNoInteractions(deviceOsStateRepository);
    }

    @Test
    void findEndOfSupportAt_windowsState_endOfSupportOfTheReleaseOfItsVersionAndProduct() {
        // setup
        DeviceOsStateResponse response = DeviceOsStateResponse.builder()
                .platform(OsPlatform.WINDOWS).osVersion("11 24H2").osProductName("Windows 11 Pro").build();
        WindowsRelease windowsRelease = WindowsRelease.builder().cycle("11-24h2-w").build();
        LocalDate endOfSupportAt = LocalDate.parse("2026-10-13");
        when(osVersionService.findWindowsRelease(OsPlatform.WINDOWS, "11 24H2", "Windows 11 Pro"))
                .thenReturn(windowsRelease);
        when(deviceOsResponseMapper.toEndOfSupportAt(windowsRelease)).thenReturn(endOfSupportAt);

        // execution
        LocalDate found = deviceOsStateService.findEndOfSupportAt(response);

        // verifications
        assertThat(found).isEqualTo(endOfSupportAt);
    }

    @Test
    void findSupportEnded_windowsState_ruleOfTheMapperOnTheReleaseOfItsVersionAndProduct() {
        // setup
        DeviceOsStateResponse response = DeviceOsStateResponse.builder()
                .platform(OsPlatform.WINDOWS).osVersion("11 24H2").osProductName("Windows 11 Pro").build();
        WindowsRelease windowsRelease = WindowsRelease.builder().cycle("11-24h2-w").build();
        when(osVersionService.findWindowsRelease(OsPlatform.WINDOWS, "11 24H2", "Windows 11 Pro"))
                .thenReturn(windowsRelease);
        when(deviceOsResponseMapper.toSupportEnded(eq(windowsRelease), any(LocalDate.class))).thenReturn(true);

        // execution
        Boolean supportEnded = deviceOsStateService.findSupportEnded(response);

        // verifications
        assertThat(supportEnded).isTrue();
    }

    @Test
    void isNotManageable_deviceReportedNotManageable_true() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(state(OsUpdateManageabilityState.NOT_MANAGEABLE)));

        // execution
        boolean notManageable = deviceOsStateService.isNotManageable(MACHINE_ID);

        // verifications
        assertThat(notManageable).isTrue();
    }

    @ParameterizedTest
    @MethodSource("statesNotKnownToBeNotManageable")
    void isNotManageable_deviceNotKnownToBeNotManageable_false(DeviceOsState state) {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.ofNullable(state));

        // execution
        boolean notManageable = deviceOsStateService.isNotManageable(MACHINE_ID);

        // verifications
        assertThat(notManageable).isFalse();
    }

    private static Stream<Arguments> statesNotKnownToBeNotManageable() {
        DeviceOsState withoutManageability = DeviceOsState.builder().tenantId(TENANT_ID).machineId(MACHINE_ID).build();
        return Stream.of(
                Arguments.of((DeviceOsState) null),
                Arguments.of(withoutManageability),
                Arguments.of(state(null)),
                Arguments.of(state(OsUpdateManageabilityState.MANAGEABLE)));
    }

    private static DeviceOsState state(OsUpdateManageabilityState manageabilityState) {
        OsUpdateManageability manageability = OsUpdateManageability.builder()
                .state(manageabilityState)
                .reasons(List.of())
                .build();
        return DeviceOsState.builder().tenantId(TENANT_ID).machineId(MACHINE_ID).manageability(manageability).build();
    }

    @Test
    void listDeviceOsStates_machines_theirStatesOfTheCallersTenant() {
        // setup
        List<String> machineIds = List.of("machine-1", "machine-2");
        List<DeviceOsState> states = List.of(DeviceOsState.builder().machineId("machine-1").build());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, machineIds)).thenReturn(states);

        // execution
        List<DeviceOsState> deviceOsStates = deviceOsStateService.listDeviceOsStates(machineIds);

        // verifications
        assertThat(deviceOsStates).isEqualTo(states);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void countNotManageableDevices_everyOrganization_countOfThePlatformInTheTenant(List<String> organizationIds) {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.countByTenantIdAndPlatformAndManageabilityState(
                TENANT_ID, OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE)).thenReturn(4L);

        // execution
        long notManageableDeviceCount =
                deviceOsStateService.countNotManageableDevices(OsPlatform.WINDOWS, organizationIds);

        // verifications
        assertThat(notManageableDeviceCount).isEqualTo(4L);
    }

    @Test
    void countNotManageableDevices_someOrganizations_countOfTheirDevicesOnly() {
        // setup
        List<String> organizationIds = List.of("org-1", "org-2");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.countByTenantIdAndPlatformAndManageabilityStateAndOrganizationIdIn(
                TENANT_ID, OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE, organizationIds))
                .thenReturn(1L);

        // execution
        long notManageableDeviceCount =
                deviceOsStateService.countNotManageableDevices(OsPlatform.WINDOWS, organizationIds);

        // verifications
        assertThat(notManageableDeviceCount).isEqualTo(1L);
    }

    @Test
    void getOsState_deviceThatReported_itsState() {
        // setup
        DeviceOsState state = DeviceOsState.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .receivedAt(NEWEST)
                .build();
        DeviceOsStateResponse response = DeviceOsStateResponse.builder().receivedAt(NEWEST).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.of(state));
        when(deviceOsResponseMapper.toResponse(state)).thenReturn(response);

        // execution
        DeviceOsStateResponse found = deviceOsStateService.getOsState(MACHINE_ID);

        // verifications
        assertThat(found).isSameAs(response);
    }

    @Test
    void getOsState_deviceThatNeverReported_notFound() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        NotFoundException exception =
                assertThrows(NotFoundException.class, () -> deviceOsStateService.getOsState(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("The device sent no OS report: " + MACHINE_ID);
    }
}
