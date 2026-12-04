package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.DeviceOsPendingUpdateResponse;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.mapper.DeviceOsResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.repository.rmm.osupdate.DeviceOsPendingUpdateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceOsPendingUpdateServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final Instant NEWEST = Instant.parse("2026-11-20T09:14:03.120Z");
    private static final Instant OLDER = Instant.parse("2026-11-18T07:02:11Z");

    @Mock private DeviceOsPendingUpdateRepository deviceOsPendingUpdateRepository;
    @Mock private OsUpdateRepository osUpdateRepository;
    @Mock private DeviceOsStateService deviceOsStateService;
    @Mock private DeviceService deviceService;
    @Mock private DeviceOsResponseMapper deviceOsResponseMapper;
    @Mock private TenantIdProvider tenantIdProvider;

    @InjectMocks private DeviceOsPendingUpdateService deviceOsPendingUpdateService;

    @Test
    void listPendingUpdates_pendingUpdatesWithTheirOsUpdates_joinedInTheOrderOfTheRepository() {
        // setup
        DeviceOsPendingUpdate newerPending = pendingUpdate(MACHINE_ID, "kb-2", NEWEST);
        DeviceOsPendingUpdate olderPending = pendingUpdate(MACHINE_ID, "kb-1", OLDER);
        OsUpdate osUpdateOne = osUpdate("kb-1");
        OsUpdate osUpdateTwo = osUpdate("kb-2");
        DeviceOsPendingUpdateResponse newerResponse = DeviceOsPendingUpdateResponse.builder().identifier("kb-2").build();
        DeviceOsPendingUpdateResponse olderResponse = DeviceOsPendingUpdateResponse.builder().identifier("kb-1").build();
        stubManageableDevice();
        when(deviceOsPendingUpdateRepository
                .findByTenantIdAndMachineIdOrderByDiscoveredAtDescIdentifierAsc(TENANT_ID, MACHINE_ID))
                .thenReturn(List.of(newerPending, olderPending));
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                TENANT_ID, OsPlatform.WINDOWS, List.of("kb-2", "kb-1")))
                .thenReturn(List.of(osUpdateOne, osUpdateTwo));
        when(deviceOsResponseMapper.toResponse(newerPending, osUpdateTwo)).thenReturn(newerResponse);
        when(deviceOsResponseMapper.toResponse(olderPending, osUpdateOne)).thenReturn(olderResponse);

        // execution
        List<DeviceOsPendingUpdateResponse> found = deviceOsPendingUpdateService.listPendingUpdates(MACHINE_ID);

        // verifications
        assertThat(found).containsExactly(newerResponse, olderResponse);
    }

    @Test
    void listPendingUpdates_pendingUpdateWhoseOsUpdateIsNotStored_leftOut() {
        // setup
        DeviceOsPendingUpdate described = pendingUpdate(MACHINE_ID, "kb-2", NEWEST);
        DeviceOsPendingUpdate notDescribed = pendingUpdate(MACHINE_ID, "kb-1", OLDER);
        OsUpdate osUpdateTwo = osUpdate("kb-2");
        DeviceOsPendingUpdateResponse response = DeviceOsPendingUpdateResponse.builder().identifier("kb-2").build();
        stubManageableDevice();
        when(deviceOsPendingUpdateRepository
                .findByTenantIdAndMachineIdOrderByDiscoveredAtDescIdentifierAsc(TENANT_ID, MACHINE_ID))
                .thenReturn(List.of(described, notDescribed));
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                TENANT_ID, OsPlatform.WINDOWS, List.of("kb-2", "kb-1")))
                .thenReturn(List.of(osUpdateTwo));
        when(deviceOsResponseMapper.toResponse(described, osUpdateTwo)).thenReturn(response);

        // execution
        List<DeviceOsPendingUpdateResponse> found = deviceOsPendingUpdateService.listPendingUpdates(MACHINE_ID);

        // verifications
        assertThat(found).containsExactly(response);
    }

    @Test
    void listPendingUpdates_deviceWithoutPendingUpdates_emptyAndNoOsUpdateRead() {
        // setup
        stubManageableDevice();
        when(deviceOsPendingUpdateRepository
                .findByTenantIdAndMachineIdOrderByDiscoveredAtDescIdentifierAsc(TENANT_ID, MACHINE_ID))
                .thenReturn(List.of());

        // execution
        List<DeviceOsPendingUpdateResponse> found = deviceOsPendingUpdateService.listPendingUpdates(MACHINE_ID);

        // verifications
        assertThat(found).isEmpty();
        verifyNoInteractions(osUpdateRepository, deviceOsResponseMapper);
    }

    @Test
    void listPendingUpdates_deviceThatIsNotManageable_emptyAndItsStoredPendingUpdatesNotRead() {
        // setup
        when(deviceOsStateService.isNotManageable(MACHINE_ID)).thenReturn(true);

        // execution
        List<DeviceOsPendingUpdateResponse> found = deviceOsPendingUpdateService.listPendingUpdates(MACHINE_ID);

        // verifications
        assertThat(found).isEmpty();
        verifyNoInteractions(deviceOsPendingUpdateRepository, osUpdateRepository, deviceOsResponseMapper);
    }

    @Test
    void listPendingUpdates_unknownDevice_throwsDeviceNotFound() {
        // setup
        doThrow(new DeviceNotFoundException("Device not found: " + MACHINE_ID))
                .when(deviceService).verifyExists(MACHINE_ID);

        // execution
        DeviceNotFoundException ex = assertThrows(DeviceNotFoundException.class,
                () -> deviceOsPendingUpdateService.listPendingUpdates(MACHINE_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Device not found: " + MACHINE_ID);
        verifyNoInteractions(deviceOsPendingUpdateRepository, osUpdateRepository);
    }

    private void stubManageableDevice() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateService.isNotManageable(MACHINE_ID)).thenReturn(false);
    }

    private static DeviceOsPendingUpdate pendingUpdate(String machineId, String identifier, Instant discoveredAt) {
        return DeviceOsPendingUpdate.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .discoveredAt(discoveredAt)
                .build();
    }

    private static OsUpdate osUpdate(String identifier) {
        return OsUpdate.builder().tenantId(TENANT_ID).platform(OsPlatform.WINDOWS).identifier(identifier).build();
    }
}
