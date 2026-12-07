package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSettingsRepository;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyDeviceGroup;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyDeviceGrouper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

// OS Auto-Update, "Add new devices automatically".
@Slf4j
@Service
@RequiredArgsConstructor
public class OsUpdatePolicyAutoAddService {

    private final OsUpdateSettingsRepository osUpdateSettingsRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyDeviceGrouper osUpdatePolicyDeviceGrouper;
    private final OsUpdatePolicyChooser osUpdatePolicyChooser;

    // The device reports its OS for the first time: it joins the policy OsUpdatePolicyChooser chooses. It stays
    // without a policy when the tenant switched this off, it is not a manageable Windows device, its product
    // type is not reported or no policy names a device of that type: no policy is made here.
    // WARNING: call it before the first report is stored. A policy another save changed meanwhile fails here, the
    // report is delivered again and the device is tried again; after the report is stored it is never tried.
    public void addNewDevice(DeviceOsState reportedState) {
        String tenantId = reportedState.getTenantId();
        String machineId = reportedState.getMachineId();
        boolean addable = isManageableWindowsDevice(reportedState) && isSwitchedOn(tenantId);
        if (!addable) {
            return;
        }
        List<OsUpdatePolicy> osUpdatePolicies = osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantId);
        boolean named = osUpdatePolicies.stream()
                .anyMatch(osUpdatePolicy -> toMachineIds(osUpdatePolicy).contains(machineId));
        if (osUpdatePolicies.isEmpty() || named) {
            return;
        }
        List<DeviceOsState> tenantDeviceOsStates =
                deviceOsStateRepository.findPlacementFieldsByTenantIdAndPlatform(tenantId, OsPlatform.WINDOWS);
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                osUpdatePolicyDeviceGrouper.group(osUpdatePolicies, tenantDeviceOsStates);
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyChooser.choose(reportedState, osUpdatePolicyDeviceGroups);
        if (osUpdatePolicy == null) {
            return;
        }
        List<String> machineIds = new ArrayList<>(toMachineIds(osUpdatePolicy));
        machineIds.add(machineId);
        osUpdatePolicy.setMachineIds(machineIds);
        osUpdatePolicy.setUpdatedAt(Instant.now());
        osUpdatePolicyRepository.save(osUpdatePolicy);
        log.info("New device {} joined the OS update policy {}", machineId, osUpdatePolicy.getId());
    }

    // A tenant that saved no settings has no document: the defaults of OsUpdateSettings.
    private boolean isSwitchedOn(String tenantId) {
        return osUpdateSettingsRepository.findByTenantId(tenantId)
                .orElseGet(OsUpdateSettings::new)
                .isAddNewDevicesAutomatically();
    }

    private boolean isManageableWindowsDevice(DeviceOsState deviceOsState) {
        OsUpdateManageability osUpdateManageability = deviceOsState.getManageability();
        boolean windows = deviceOsState.getPlatform() == OsPlatform.WINDOWS;
        boolean manageable = osUpdateManageability != null
                && osUpdateManageability.getState() == OsUpdateManageabilityState.MANAGEABLE;
        return windows && manageable;
    }

    // A policy stored before the device list moved to the top level has no list.
    private List<String> toMachineIds(OsUpdatePolicy osUpdatePolicy) {
        return osUpdatePolicy.getMachineIds() == null ? List.of() : osUpdatePolicy.getMachineIds();
    }
}
