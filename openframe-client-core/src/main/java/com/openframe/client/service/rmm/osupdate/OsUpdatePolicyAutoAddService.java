package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSettingsRepository;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

// OS Auto-Update, "Add new devices automatically".
@Slf4j
@Service
@RequiredArgsConstructor
public class OsUpdatePolicyAutoAddService {

    private final OsUpdateSettingsRepository osUpdateSettingsRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final OsUpdatePolicyChooser osUpdatePolicyChooser;

    // The device reports its OS for the first time: it joins the policy OsUpdatePolicyChooser chooses. It stays
    // without a policy when the tenant switched this off, it is not a manageable Windows device, its agent cannot
    // install OS updates, its product type is not reported or no policy fits: no policy is made here.
    // WARNING: call it before the first report is stored: the policy is only set on reportedState here and is
    // stored with it; after the report is stored the device is never tried.
    public void addNewDevice(DeviceOsState reportedState) {
        String tenantId = reportedState.getTenantId();
        String machineId = reportedState.getMachineId();
        OsProductType osProductType = reportedState.getOsProductType();
        boolean placeable = isManageableWindowsDevice(reportedState)
                && reportedState.isOsUpdateInstallable()
                && osProductType != null;
        if (!placeable || !isSwitchedOn(tenantId)) {
            return;
        }
        List<OsUpdatePolicy> policiesOfProductType =
                osUpdatePolicyRepository.findByTenantIdAndOsProductType(tenantId, osProductType);
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyChooser.choose(reportedState, policiesOfProductType);
        if (osUpdatePolicy == null) {
            return;
        }
        String osUpdatePolicyId = osUpdatePolicy.getId();
        reportedState.setOsUpdatePolicyId(osUpdatePolicyId);
        log.info("New device {} joined the OS update policy {}", machineId, osUpdatePolicyId);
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
}
