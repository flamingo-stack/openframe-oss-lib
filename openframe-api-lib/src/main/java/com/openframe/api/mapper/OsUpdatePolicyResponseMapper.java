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

    public OsUpdatePolicyResponse toResponse(OsUpdatePolicy osUpdatePolicy) {
        // A policy stored before the device list moved to the top level has no list.
        List<String> machineIds = osUpdatePolicy.getMachineIds() == null ? List.of() : osUpdatePolicy.getMachineIds();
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
