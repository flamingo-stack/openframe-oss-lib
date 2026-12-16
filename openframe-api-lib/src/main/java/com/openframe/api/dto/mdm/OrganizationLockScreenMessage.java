package com.openframe.api.dto.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrganizationLockScreenMessage {
    private String organizationId;
    private String message;
    private String effectiveMessage;
    private String updatedBy;
    private Instant updatedAt;
}
