package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdatePolicyResponseMapper {

    // machineIds: the devices the policy names, they are stored with the devices (DeviceOsState.osUpdatePolicyId).
    public OsUpdatePolicyResponse toResponse(OsUpdatePolicy osUpdatePolicy, List<String> machineIds) {
        OsUpdateIncidentSettings incidentSettings = osUpdatePolicy.getIncidentSettings() == null
                ? new OsUpdateIncidentSettings() : osUpdatePolicy.getIncidentSettings();
        int deviceCount = machineIds.size();
        List<String> organizationIds = osUpdatePolicy.getOrganizationIds() == null
                ? List.of() : osUpdatePolicy.getOrganizationIds();
        return OsUpdatePolicyResponse.builder()
                .id(osUpdatePolicy.getId())
                .name(osUpdatePolicy.getName())
                .enabled(osUpdatePolicy.isEnabled())
                .restartDeadlineSeconds(osUpdatePolicy.getRestartDeadlineSeconds())
                .restartCountdownSeconds(osUpdatePolicy.getRestartCountdownSeconds())
                .installWindow(osUpdatePolicy.getInstallWindow())
                .daysAfterRelease(osUpdatePolicy.getDaysAfterRelease())
                .incidentSettings(incidentSettings)
                .machineIds(machineIds)
                .deviceCount(deviceCount)
                .organizationIds(organizationIds)
                .osProductType(osUpdatePolicy.getOsProductType())
                .createdAt(osUpdatePolicy.getCreatedAt())
                .updatedAt(osUpdatePolicy.getUpdatedAt())
                .build();
    }
}
