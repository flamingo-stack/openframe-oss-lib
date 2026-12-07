package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnLeftOutDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnLeftOutReason;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyTurnOnResponseMapper {

    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper;

    public OsUpdatePolicyTurnOnPreviewResponse toPreviewResponse(OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan) {
        List<OsUpdatePolicyTurnOnTargetResponse> targets = osUpdatePolicyTurnOnPlan.getTargets().stream()
                .map(this::toTargetResponse)
                .toList();
        List<OsUpdatePolicyTurnOnLeftOutDeviceResponse> leftOutDevices = new ArrayList<>();
        osUpdatePolicyTurnOnPlan.getNotManageableDeviceOsStates().forEach(deviceOsState ->
                leftOutDevices.add(toLeftOutDeviceResponse(
                        deviceOsState, OsUpdatePolicyTurnOnLeftOutReason.NOT_MANAGEABLE)));
        osUpdatePolicyTurnOnPlan.getProductTypeNotReportedDeviceOsStates().forEach(deviceOsState ->
                leftOutDevices.add(toLeftOutDeviceResponse(
                        deviceOsState, OsUpdatePolicyTurnOnLeftOutReason.PRODUCT_TYPE_NOT_REPORTED)));
        return OsUpdatePolicyTurnOnPreviewResponse.builder()
                .targets(targets)
                .leftOutDevices(leftOutDevices)
                .build();
    }

    private OsUpdatePolicyTurnOnTargetResponse toTargetResponse(OsUpdatePolicyTurnOnTarget osUpdatePolicyTurnOnTarget) {
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyTurnOnTarget.getOsUpdatePolicy();
        OsUpdatePolicyResponse osUpdatePolicyResponse = osUpdatePolicyResponseMapper.toResponse(osUpdatePolicy);
        boolean stored = osUpdatePolicy.getId() != null;
        List<String> addedMachineIds = osUpdatePolicyTurnOnTarget.getAddedMachineIds();
        int addedDeviceCount = addedMachineIds.size();
        return OsUpdatePolicyTurnOnTargetResponse.builder()
                .osUpdatePolicy(stored ? osUpdatePolicyResponse : null)
                .newPolicy(stored ? null : osUpdatePolicyResponse)
                .addedMachineIds(addedMachineIds)
                .addedDeviceCount(addedDeviceCount)
                .build();
    }

    private OsUpdatePolicyTurnOnLeftOutDeviceResponse toLeftOutDeviceResponse(
            DeviceOsState deviceOsState, OsUpdatePolicyTurnOnLeftOutReason reason) {
        return OsUpdatePolicyTurnOnLeftOutDeviceResponse.builder()
                .machineId(deviceOsState.getMachineId())
                .reason(reason)
                .manageability(deviceOsState.getManageability())
                .build();
    }
}
