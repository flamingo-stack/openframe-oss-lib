package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdatePolicyResponseMapper {

    public OsUpdatePolicyResponse toResponse(OsUpdatePolicy osUpdatePolicy) {
        return OsUpdatePolicyResponse.builder()
                .id(osUpdatePolicy.getId())
                .name(osUpdatePolicy.getName())
                .machineIds(osUpdatePolicy.getMachineIds())
                .createdAt(osUpdatePolicy.getCreatedAt())
                .updatedAt(osUpdatePolicy.getUpdatedAt())
                .build();
    }
}
