package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdateNotManageableDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyTurnOnResponseMapper {

    // The reason of a device whose agent cannot install OS updates; the agent never names it.
    public static final String AGENT_CANNOT_INSTALL = "AGENT_CANNOT_INSTALL";

    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper;

    // machineIdsByPolicyId: the devices the stored policies of the plan name now. No entry = the policy names none.
    public OsUpdatePolicyTurnOnPreviewResponse toPreviewResponse(OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan,
                                                                 Map<String, List<String>> machineIdsByPolicyId) {
        List<OsUpdatePolicyTurnOnTargetResponse> targets = osUpdatePolicyTurnOnPlan.getTargets().stream()
                .map(osUpdatePolicyTurnOnTarget -> toTargetResponse(osUpdatePolicyTurnOnTarget, machineIdsByPolicyId))
                .toList();
        List<OsUpdateNotManageableDeviceResponse> notManageableDevices =
                osUpdatePolicyTurnOnPlan.getNotManageableDeviceOsStates().stream()
                .map(OsUpdatePolicyTurnOnResponseMapper::toNotManageableDeviceResponse)
                .toList();
        int productTypeNotReportedDeviceCount =
                osUpdatePolicyTurnOnPlan.getProductTypeNotReportedDeviceOsStates().size();
        return OsUpdatePolicyTurnOnPreviewResponse.builder()
                .targets(targets)
                .notManageableDeviceCount(notManageableDevices.size())
                .notManageableDevices(notManageableDevices)
                .productTypeNotReportedDeviceCount(productTypeNotReportedDeviceCount)
                .build();
    }

    private static OsUpdateNotManageableDeviceResponse toNotManageableDeviceResponse(DeviceOsState deviceOsState) {
        OsUpdateManageability manageability = deviceOsState.getManageability();
        List<String> reasons = new ArrayList<>();
        if (manageability != null && manageability.getReasons() != null) {
            reasons.addAll(manageability.getReasons());
        }
        if (!deviceOsState.isOsUpdateInstallable()) {
            reasons.add(AGENT_CANNOT_INSTALL);
        }
        return OsUpdateNotManageableDeviceResponse.builder()
                .machineId(deviceOsState.getMachineId())
                .reasons(reasons)
                .build();
    }

    // A new policy names only the added devices.
    private OsUpdatePolicyTurnOnTargetResponse toTargetResponse(OsUpdatePolicyTurnOnTarget osUpdatePolicyTurnOnTarget,
                                                                Map<String, List<String>> machineIdsByPolicyId) {
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyTurnOnTarget.getOsUpdatePolicy();
        List<String> addedMachineIds = osUpdatePolicyTurnOnTarget.getAddedMachineIds();
        String id = osUpdatePolicy.getId();
        boolean stored = id != null;
        List<String> machineIds = stored ? machineIdsByPolicyId.getOrDefault(id, List.of()) : addedMachineIds;
        OsUpdatePolicyResponse osUpdatePolicyResponse =
                osUpdatePolicyResponseMapper.toResponse(osUpdatePolicy, machineIds);
        int addedDeviceCount = addedMachineIds.size();
        return OsUpdatePolicyTurnOnTargetResponse.builder()
                .osUpdatePolicy(stored ? osUpdatePolicyResponse : null)
                .newPolicy(stored ? null : osUpdatePolicyResponse)
                .addedDeviceCount(addedDeviceCount)
                .addedMachineIds(addedMachineIds)
                .build();
    }
}
