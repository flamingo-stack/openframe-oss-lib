package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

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
        int notManageableDeviceCount = osUpdatePolicyTurnOnPlan.getNotManageableDeviceOsStates().size();
        int productTypeNotReportedDeviceCount =
                osUpdatePolicyTurnOnPlan.getProductTypeNotReportedDeviceOsStates().size();
        return OsUpdatePolicyTurnOnPreviewResponse.builder()
                .targets(targets)
                .notManageableDeviceCount(notManageableDeviceCount)
                .productTypeNotReportedDeviceCount(productTypeNotReportedDeviceCount)
                .build();
    }

    private OsUpdatePolicyTurnOnTargetResponse toTargetResponse(OsUpdatePolicyTurnOnTarget osUpdatePolicyTurnOnTarget) {
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyTurnOnTarget.getOsUpdatePolicy();
        OsUpdatePolicyResponse osUpdatePolicyResponse = osUpdatePolicyResponseMapper.toResponse(osUpdatePolicy);
        boolean stored = osUpdatePolicy.getId() != null;
        int addedDeviceCount = osUpdatePolicyTurnOnTarget.getAddedMachineIds().size();
        return OsUpdatePolicyTurnOnTargetResponse.builder()
                .osUpdatePolicy(stored ? osUpdatePolicyResponse : null)
                .newPolicy(stored ? null : osUpdatePolicyResponse)
                .addedDeviceCount(addedDeviceCount)
                .build();
    }
}
