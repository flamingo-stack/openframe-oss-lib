package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.DeviceOsStateResponse;
import com.openframe.api.mapper.DeviceOsResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.osupdate.release.WindowsRelease;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.springframework.util.CollectionUtils.isEmpty;

// Reads the OS state a device reported. The end of support of its Windows version is not part of that state:
// it comes from the reference, on demand.
// WARNING: client-core has a DeviceOsStateService bean too; the name keeps both in one context
@Service("apiDeviceOsStateService")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceOsStateService {

    private final DeviceOsStateRepository deviceOsStateRepository;
    private final DeviceService deviceService;
    private final OsVersionService osVersionService;
    private final DeviceOsResponseMapper deviceOsResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    // null = the device exists and never sent an OS report.
    public DeviceOsStateResponse findOsState(String machineId) {
        deviceService.verifyExists(machineId);
        Optional<DeviceOsState> deviceOsState =
                deviceOsStateRepository.findByTenantIdAndMachineId(tenantIdProvider.getTenantId(), machineId);
        return deviceOsState
                .map(deviceOsResponseMapper::toResponse)
                .orElse(null);
    }

    public DeviceOsStateResponse getOsState(String machineId) {
        DeviceOsStateResponse deviceOsStateResponse = findOsState(machineId);
        if (deviceOsStateResponse == null) {
            throw new NotFoundException("The device sent no OS report: " + machineId);
        }
        return deviceOsStateResponse;
    }

    // WARNING: read apart from the state, only when the field is asked for: the reference is another system and
    // must neither slow the state down nor fail it. null = no end of support is known for the device.
    public LocalDate findEndOfSupportAt(DeviceOsStateResponse deviceOsStateResponse) {
        WindowsRelease windowsRelease = findWindowsRelease(deviceOsStateResponse);
        return deviceOsResponseMapper.toEndOfSupportAt(windowsRelease);
    }

    public Boolean findSupportEnded(DeviceOsStateResponse deviceOsStateResponse) {
        WindowsRelease windowsRelease = findWindowsRelease(deviceOsStateResponse);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return deviceOsResponseMapper.toSupportEnded(windowsRelease, today);
    }

    private WindowsRelease findWindowsRelease(DeviceOsStateResponse deviceOsStateResponse) {
        return osVersionService.findWindowsRelease(deviceOsStateResponse.getPlatform(),
                deviceOsStateResponse.getOsVersion(), deviceOsStateResponse.getOsProductName());
    }

    public boolean isNotManageable(String machineId) {
        Optional<DeviceOsState> deviceOsState =
                deviceOsStateRepository.findByTenantIdAndMachineId(tenantIdProvider.getTenantId(), machineId);
        return deviceOsState
                .map(DeviceOsState::getManageability)
                .map(OsUpdateManageability::getState)
                .filter(OsUpdateManageabilityState.NOT_MANAGEABLE::equals)
                .isPresent();
    }

    public List<DeviceOsState> listDeviceOsStates(Collection<String> machineIds) {
        return deviceOsStateRepository.findByTenantIdAndMachineIdIn(tenantIdProvider.getTenantId(), machineIds);
    }

    // Organizations null or empty = every organization.
    public long countNotManageableDevices(OsPlatform platform, List<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        if (isEmpty(organizationIds)) {
            return deviceOsStateRepository.countByTenantIdAndPlatformAndManageabilityState(
                    tenantId, platform, OsUpdateManageabilityState.NOT_MANAGEABLE);
        }
        return deviceOsStateRepository.countByTenantIdAndPlatformAndManageabilityStateAndOrganizationIdIn(
                tenantId, platform, OsUpdateManageabilityState.NOT_MANAGEABLE, organizationIds);
    }
}
